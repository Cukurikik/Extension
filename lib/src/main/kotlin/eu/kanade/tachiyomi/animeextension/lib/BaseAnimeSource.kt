package eu.kanade.tachiyomi.animeextension.lib

import android.app.Application
import android.content.SharedPreferences
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animeextension.lib.extractor.ExtractedStream
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

data class AnimeMeta(
    val title: String,
    val thumbnailUrl: String?,
    val description: String?,
    val genre: String?,
)

object ExtensionUtils {

    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val BLOCKED_EMBED_HOSTS = listOf(
        "facebook.com",
        "connect.facebook.net",
        "twitter.com",
        "platform.twitter.com",
        "googletagmanager.com",
        "google-analytics.com",
        "doubleclick.net",
        "googlesyndication.com",
        "google.com/recaptcha",
        "recaptcha.net",
        "disqus.com",
        "histats.com",
        "addthis.com",
        "cloudflareinsights.com",
        "youtube.com/subscribe_embed",
    )

    private val EPISODE_NUMBER_REGEX = Regex("""(?:ep(?:isode)?\s*[-:.]?\s*)?(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)

    fun buildHardenedClient(base: OkHttpClient): OkHttpClient =
        base.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .rateLimit(3, 1.seconds)
            .addInterceptor(NetworkHardeningInterceptor())
            .build()

    fun addCustomBaseUrlPreference(
        screen: PreferenceScreen,
        defaultBaseUrl: String,
        prefKey: String = BaseUrlConfig.PREF_CUSTOM_BASE_URL_KEY,
    ) {
        val pref = EditTextPreference(screen.context).apply {
            key = prefKey
            title = "Custom Base URL (Mirror)"
            summary = "Domain aktif saat ini atau kosongkan untuk bawaan: $defaultBaseUrl"
            dialogTitle = "Override Domain / Mirror"
            setDefaultValue("")
            setOnPreferenceChangeListener { _, newValue ->
                val raw = (newValue as? String)?.trim().orEmpty()
                if (raw.isEmpty()) return@setOnPreferenceChangeListener true
                val sanitized = BaseUrlConfig.sanitizeCustomBaseUrl(raw, "")
                sanitized.isNotEmpty()
            }
        }
        screen.addPreference(pref)
    }

    fun buildDefaultHeaders(baseUrl: String, userAgent: String = DEFAULT_USER_AGENT): Headers.Builder =
        Headers.Builder()
            .add("User-Agent", userAgent)
            .add("Referer", baseUrl.trimEnd('/') + "/")
            .add("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .add("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")

    fun normalizeUrl(rawUrl: String?, pageUrl: String? = null): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (
            lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("about:") ||
            lower.startsWith("mailto:") ||
            lower == "#"
        ) {
            return null
        }
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            pageUrl != null -> pageUrl.toHttpUrlOrNull()?.resolve(trimmed)?.toString()
            else -> null
        }
    }

    fun cleanImageUrl(img: Element?, pageUrl: String? = null): String? {
        if (img == null) return null
        val candidates = listOf(
            img.attr("data-src"),
            img.attr("data-lazy-src"),
            img.attr("data-original"),
            img.attr("srcset").substringBefore(",").trim().substringBefore(" "),
            img.attr("src"),
        )
        for (raw in candidates) {
            val normalized = normalizeUrl(raw, pageUrl) ?: continue
            val lower = normalized.lowercase()
            if (
                lower.contains("loader.gif") ||
                lower.contains("loading.gif") ||
                lower.contains("placeholder") ||
                lower.endsWith("/logo.png") ||
                lower.endsWith("/logo.svg")
            ) {
                continue
            }
            return normalized
        }
        return null
    }

    fun parseOgDetails(doc: Document, genreSelector: String? = null, pageUrl: String? = null): AnimeMeta {
        val rawTitle = doc.selectFirst("meta[property=og:title]")?.attr("content")
            ?.ifBlank { null }
            ?: doc.selectFirst("h1.entry-title, h1")?.text()?.trim()
            ?: doc.title()
        val thumb = normalizeUrl(
            doc.selectFirst("meta[property=og:image]")?.attr("content")
                ?.ifBlank { doc.selectFirst("meta[name=twitter:image]")?.attr("content").orEmpty() },
            pageUrl,
        )
        val desc = doc.selectFirst("meta[property=og:description], meta[name=description]")
            ?.attr("content")
            ?.trim()
            ?.ifBlank { null }
        val genre = genreSelector?.let { sel ->
            doc.select(sel)
                .map { it.text().trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(", ")
                .ifBlank { null }
        }
        return AnimeMeta(
            title = rawTitle.trim(),
            thumbnailUrl = thumb,
            description = desc,
            genre = genre,
        )
    }

    fun applyMeta(anime: SAnime, meta: AnimeMeta): SAnime = anime.apply {
        if (meta.title.isNotBlank()) title = meta.title
        if (!meta.thumbnailUrl.isNullOrBlank()) thumbnail_url = meta.thumbnailUrl
        if (!meta.description.isNullOrBlank()) description = meta.description
        if (!meta.genre.isNullOrBlank()) genre = meta.genre
    }

    fun extractEpisodeNumber(text: String, fallback: Float): Float {
        val match = EPISODE_NUMBER_REGEX.find(text.trim())
        return match?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: fallback
    }

    fun isLikelyBlockedEmbed(url: String): Boolean {
        val lower = url.lowercase()
        return BLOCKED_EMBED_HOSTS.any { lower.contains(it) }
    }

    fun headersForStream(referer: String, userAgent: String = DEFAULT_USER_AGENT): Headers =
        Headers.Builder()
            .add("Referer", referer)
            .add("User-Agent", userAgent)
            .build()

    fun toAniyomiVideos(streams: List<ExtractedStream>): List<Video> =
        streams.map { stream ->
            val headers = Headers.Builder().apply {
                stream.headers.forEach { (k, v) -> add(k, v) }
            }.build()
            val subtitles = stream.subtitles.map { Track(it.url, it.lang) }
            Video(
                url = stream.url,
                quality = stream.quality,
                videoUrl = stream.url,
                headers = headers,
                subtitleTracks = subtitles,
            )
        }

    /**
     * Exact Aniyomi/Tachiyomi HttpSource.generateId algorithm:
     * MD5("${name.lowercase()}/$lang/$versionId"), first 8 bytes big-endian masked with Long.MAX_VALUE.
     */
    fun computeSourceId(name: String, lang: String, versionId: Int = 1): Long {
        val key = "${name.lowercase()}/$lang/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray(Charsets.UTF_8))
        var result = 0L
        for (i in 0..7) {
            result = result or ((bytes[i].toLong() and 0xffL) shl (8 * (7 - i)))
        }
        return result and Long.MAX_VALUE
    }
}

abstract class BaseHttpAnimeSource : AnimeHttpSource(), ConfigurableAnimeSource {

    abstract val defaultBaseUrl: String

    protected val preferences: SharedPreferences by lazy {
        Injekt.get<Application>().getSharedPreferences("source_$id", 0x0000)
    }

    override val baseUrl: String
        get() = BaseUrlConfig.sanitizeCustomBaseUrl(
            preferences.getString(BaseUrlConfig.PREF_CUSTOM_BASE_URL_KEY, null),
            defaultBaseUrl,
        )

    override val client: OkHttpClient by lazy {
        ExtensionUtils.buildHardenedClient(network.client)
    }

    override fun headersBuilder(): Headers.Builder = ExtensionUtils.buildDefaultHeaders(baseUrl)

    override fun getSourcePreferences(): SharedPreferences = preferences

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        ExtensionUtils.addCustomBaseUrlPreference(screen, defaultBaseUrl)
    }
}

abstract class BaseParsedAnimeSource : ParsedAnimeHttpSource(), ConfigurableAnimeSource {

    abstract val defaultBaseUrl: String

    protected open fun fallbackAnimeSelectors(): List<String> = emptyList()

    protected val preferences: SharedPreferences by lazy {
        Injekt.get<Application>().getSharedPreferences("source_$id", 0x0000)
    }

    override val baseUrl: String
        get() = BaseUrlConfig.sanitizeCustomBaseUrl(
            preferences.getString(BaseUrlConfig.PREF_CUSTOM_BASE_URL_KEY, null),
            defaultBaseUrl,
        )

    override val client: OkHttpClient by lazy {
        ExtensionUtils.buildHardenedClient(network.client)
    }

    override fun headersBuilder(): Headers.Builder = ExtensionUtils.buildDefaultHeaders(baseUrl)

    override fun getSourcePreferences(): SharedPreferences = preferences

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        ExtensionUtils.addCustomBaseUrlPreference(screen, defaultBaseUrl)
    }

    override fun popularAnimeParse(response: Response): AnimesPage =
        parseCatalogWithFallback(
            response = response,
            primarySelector = popularAnimeSelector(),
            nextPageSelector = popularAnimeNextPageSelector(),
            mapper = ::popularAnimeFromElement,
        )

    override fun latestUpdatesParse(response: Response): AnimesPage =
        parseCatalogWithFallback(
            response = response,
            primarySelector = latestUpdatesSelector(),
            nextPageSelector = latestUpdatesNextPageSelector(),
            mapper = ::latestUpdatesFromElement,
        )

    override fun searchAnimeParse(response: Response): AnimesPage =
        parseCatalogWithFallback(
            response = response,
            primarySelector = searchAnimeSelector(),
            nextPageSelector = searchAnimeNextPageSelector(),
            mapper = ::searchAnimeFromElement,
        )

    private fun parseCatalogWithFallback(
        response: Response,
        primarySelector: String,
        nextPageSelector: String?,
        mapper: (Element) -> SAnime,
    ): AnimesPage {
        val pageUrl = response.request.url.toString()
        val body = response.use { it.body?.string().orEmpty() }
        CloudflareDetector.throwIfChallenge(body, pageUrl, response.code)

        val doc = Jsoup.parse(body, pageUrl)
        var elements = doc.select(primarySelector)
        if (elements.isEmpty()) {
            for (fallback in fallbackAnimeSelectors()) {
                val found = doc.select(fallback)
                if (found.isNotEmpty()) {
                    elements = found
                    break
                }
            }
        }

        val items = elements
            .mapNotNull { el ->
                runCatching { mapper(el) }.getOrNull()?.takeIf { it.url.isNotBlank() && it.title.isNotBlank() }
            }
            .distinctBy { it.url }

        val hasNextPage = nextPageSelector?.let { sel -> doc.selectFirst(sel) != null } ?: false
        return AnimesPage(items, hasNextPage)
    }
}
