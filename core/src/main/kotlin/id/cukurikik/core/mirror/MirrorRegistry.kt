package id.cukurikik.core.mirror

import id.cukurikik.core.network.CoreBaseUrlConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

@Serializable
data class MirrorManifest(
    val version: Int = 1,
    @SerialName("generated_at")
    val generatedAt: String = "",
    val sources: Map<String, SourceMirrorEntry> = emptyMap(),
)

@Serializable
data class SourceMirrorEntry(
    val primary: String,
    val mirrors: List<String> = emptyList(),
    @SerialName("api_base")
    val apiBase: String? = null,
    val status: String = "unknown",
    @SerialName("http_code")
    val httpCode: Int? = null,
    @SerialName("card_count")
    val cardCount: Int? = null,
    @SerialName("last_checked_at")
    val lastCheckedAt: String? = null,
    @SerialName("last_error")
    val lastError: String? = null,
)

/**
 * Thread-safe mirror registry with TTL manifest cache and temporary dead-domain quarantine.
 */
class MirrorRegistry(
    private val cacheTtlMs: Long = TimeUnit.HOURS.toMillis(6),
    private val quarantineDurationMs: Long = TimeUnit.MINUTES.toMillis(30),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private var manifest: MirrorManifest? = null
    private var lastLoadedAtMs: Long = 0L
    private val quarantinedUrls = HashMap<String, Long>()

    @Synchronized
    fun loadFromJson(rawJson: String): MirrorManifest {
        val parsed = json.decodeFromString(MirrorManifest.serializer(), rawJson)
        manifest = parsed
        lastLoadedAtMs = clock()
        return parsed
    }

    @Synchronized
    fun currentManifest(): MirrorManifest? = manifest

    @Synchronized
    fun isCacheStale(): Boolean {
        if (manifest == null) return true
        return (clock() - lastLoadedAtMs) >= cacheTtlMs
    }

    fun fetchAndUpdate(
        manifestUrl: String,
        client: OkHttpClient,
        force: Boolean = false,
    ): Boolean {
        if (!force && !isCacheStale()) return false
        val body = runCatching {
            client.newCall(Request.Builder().url(manifestUrl).get().build())
                .execute()
                .use { response ->
                    if (!response.isSuccessful) null else response.body?.string()
                }
        }.getOrNull() ?: return false
        return runCatching {
            loadFromJson(body)
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun markDead(url: String) {
        val normalized = normalizeUrl(url) ?: return
        quarantinedUrls[normalized] = clock() + quarantineDurationMs
    }

    @Synchronized
    fun markAlive(url: String) {
        val normalized = normalizeUrl(url) ?: return
        quarantinedUrls.remove(normalized)
    }

    @Synchronized
    fun isQuarantined(url: String): Boolean {
        val normalized = normalizeUrl(url) ?: return false
        val expiresAt = quarantinedUrls[normalized] ?: return false
        if (clock() >= expiresAt) {
            quarantinedUrls.remove(normalized)
            return false
        }
        return true
    }

    @Synchronized
    fun candidateUrls(
        sourceId: String,
        defaultBaseUrl: String,
        customOverride: String? = null,
        extraFallbacks: List<String> = emptyList(),
    ): List<String> {
        val ordered = LinkedHashSet<String>()
        if (!customOverride.isNullOrBlank()) {
            val sanitized = CoreBaseUrlConfig.sanitizeCustomBaseUrl(customOverride, "")
            if (sanitized.isNotEmpty()) ordered.add(sanitized)
        }
        val entry = manifest?.sources?.get(sourceId)
        if (entry != null) {
            normalizeUrl(entry.primary)?.let(ordered::add)
            entry.mirrors.mapNotNull(::normalizeUrl).forEach(ordered::add)
        }
        normalizeUrl(defaultBaseUrl)?.let(ordered::add)
        extraFallbacks.mapNotNull(::normalizeUrl).forEach(ordered::add)

        val healthy = ordered.filterNot(::isQuarantined)
        val quarantined = ordered.filter(::isQuarantined)
        return healthy + quarantined
    }

    @Synchronized
    fun resolveActiveUrl(
        sourceId: String,
        defaultBaseUrl: String,
        customOverride: String? = null,
        extraFallbacks: List<String> = emptyList(),
    ): String = candidateUrls(sourceId, defaultBaseUrl, customOverride, extraFallbacks)
        .firstOrNull()
        ?: defaultBaseUrl.trim().trimEnd('/')

    private fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val sanitized = CoreBaseUrlConfig.sanitizeCustomBaseUrl(trimmed, "")
        return sanitized.ifEmpty { null }
    }
}
