package id.cukurikik.core.extractor

import id.cukurikik.core.model.ChallengeSignal
import id.cukurikik.core.model.StreamSource
import id.cukurikik.core.model.SubtitleTrack
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

data class CoreExtractorResult(
    val streams: List<StreamSource> = emptyList(),
    val challenge: ChallengeSignal? = null,
)

interface CoreVideoExtractor {
    val name: String
    fun canHandle(url: String): Boolean
    fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): CoreExtractorResult
}

internal object LiveHostExtractorUtils {

    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val DIRECT_MEDIA_REGEX = Regex(
        """https?://[^\s"'<>\\)]+?\.(?:m3u8|mp4)(?:\?[^\s"'<>\\)]*)?""",
        RegexOption.IGNORE_CASE,
    )

    private val SUBTITLE_JS_REGEX = Regex(
        """\{[^{}]*"?file"?\s*:\s*["']((?:https?:)?//[^"']+?\.(?:vtt|srt)[^"']*)["'][^{}]*?"?(?:label|lang)"?\s*:\s*["']([^"']+)["'][^{}]*\}""",
        RegexOption.IGNORE_CASE,
    )

    fun normalizeUrl(raw: String?, baseUrl: String): String? {
        val trimmed = raw?.replace("\\/", "/")?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("javascript:", true) || trimmed.startsWith("data:", true) -> null
            else -> baseUrl.toHttpUrlOrNull()?.resolve(trimmed)?.toString()
        }
    }

    fun originOf(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url.trimEnd('/')
        val defaultPort = (parsed.scheme == "https" && parsed.port == 443) ||
            (parsed.scheme == "http" && parsed.port == 80)
        return if (defaultPort) {
            "${parsed.scheme}://${parsed.host}"
        } else {
            "${parsed.scheme}://${parsed.host}:${parsed.port}"
        }
    }

    fun hostOf(url: String): String =
        url.toHttpUrlOrNull()?.host?.removePrefix("www.")?.lowercase() ?: url

    fun streamHeaders(referer: String, baseHeaders: Headers, includeOrigin: Boolean = false): Map<String, String> {
        val map = linkedMapOf(
            "Referer" to referer,
            "User-Agent" to (baseHeaders["User-Agent"] ?: DEFAULT_USER_AGENT),
        )
        if (includeOrigin) {
            map["Origin"] = originOf(referer)
        }
        return map
    }

    fun parseSubtitlesFromJsonArray(array: JsonArray?, baseUrl: String): List<SubtitleTrack> {
        if (array == null) return emptyList()
        return array.mapNotNull { el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
            val kind = obj["kind"]?.jsonPrimitive?.contentOrNull?.lowercase()
            if (kind == "thumbnails" || kind == "chapters") return@mapNotNull null
            val fileRaw = obj["file"]?.jsonPrimitive?.contentOrNull
                ?: obj["url"]?.jsonPrimitive?.contentOrNull
                ?: obj["src"]?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val resolved = normalizeUrl(fileRaw, baseUrl) ?: return@mapNotNull null
            val label = obj["label"]?.jsonPrimitive?.contentOrNull
                ?: obj["lang"]?.jsonPrimitive?.contentOrNull
                ?: obj["language"]?.jsonPrimitive?.contentOrNull
                ?: "Subtitle"
            SubtitleTrack(url = resolved, language = label.trim().ifBlank { "Subtitle" })
        }.distinctBy { it.url }
    }

    fun parseSubtitlesFromText(blob: String, baseUrl: String): List<SubtitleTrack> =
        SUBTITLE_JS_REGEX.findAll(blob).mapNotNull { match ->
            val url = normalizeUrl(match.groupValues[1], baseUrl) ?: return@mapNotNull null
            val lang = match.groupValues[2].trim().ifBlank { "Subtitle" }
            SubtitleTrack(url = url, language = lang)
        }.distinctBy { it.url }.toList()

    fun parseGenericMediaUrls(blob: String): List<String> =
        DIRECT_MEDIA_REGEX.findAll(blob.replace("\\/", "/"))
            .map { it.value }
            .filterNot {
                val lower = it.lowercase()
                lower.contains("trailer") || lower.contains("preview") || lower.contains("vast")
            }
            .distinct()
            .toList()

    fun mediaKind(url: String): String =
        if (url.substringBefore("?").endsWith(".m3u8", ignoreCase = true)) "HLS" else "MP4"

    fun parseSourcesFromPlayerObject(
        obj: JsonObject,
        pageUrl: String,
        serverLabel: String,
        headers: Map<String, String>,
    ): List<StreamSource> {
        val tracks = parseSubtitlesFromJsonArray(obj["tracks"] as? JsonArray, pageUrl)
        val streams = mutableListOf<StreamSource>()

        val directFile = obj["file"]?.jsonPrimitive?.contentOrNull
            ?: obj["url"]?.jsonPrimitive?.contentOrNull
            ?: obj["hls"]?.jsonPrimitive?.contentOrNull
        if (!directFile.isNullOrBlank()) {
            normalizeUrl(directFile, pageUrl)?.let { resolved ->
                val kind = mediaKind(resolved)
                streams.add(
                    StreamSource(
                        url = resolved,
                        quality = "$serverLabel ($kind)",
                        headers = headers,
                        subtitles = tracks,
                        sourceHost = hostOf(pageUrl),
                    ),
                )
            }
        }

        val sourcesArray = obj["sources"] as? JsonArray
        sourcesArray?.forEach { el ->
            val sObj = runCatching { el.jsonObject }.getOrNull() ?: return@forEach
            val raw = sObj["file"]?.jsonPrimitive?.contentOrNull
                ?: sObj["url"]?.jsonPrimitive?.contentOrNull
                ?: sObj["src"]?.jsonPrimitive?.contentOrNull
                ?: return@forEach
            val resolved = normalizeUrl(raw, pageUrl) ?: return@forEach
            val label = sObj["label"]?.jsonPrimitive?.contentOrNull
                ?: sObj["quality"]?.jsonPrimitive?.contentOrNull
                ?: mediaKind(resolved)
            streams.add(
                StreamSource(
                    url = resolved,
                    quality = "$serverLabel ($label)",
                    headers = headers,
                    subtitles = tracks,
                    sourceHost = hostOf(pageUrl),
                ),
            )
        }

        return streams.distinctBy { it.url }
    }

    /**
     * Derives a lightweight OkHttpClient with an ephemeral per-extraction CookieJar
     * when the caller's client does not persist session cookies.
     */
    fun withSessionCookieJarIfMissing(base: OkHttpClient): OkHttpClient {
        if (base.cookieJar != CookieJar.NO_COOKIES) return base
        val store = HashMap<String, MutableList<Cookie>>()
        val ephemeralJar = object : CookieJar {
            @Synchronized
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val bucket = store.getOrPut(url.host) { mutableListOf() }
                for (cookie in cookies) {
                    bucket.removeAll { it.name == cookie.name && it.path == cookie.path }
                    bucket.add(cookie)
                }
            }

            @Synchronized
            override fun loadForRequest(url: HttpUrl): List<Cookie> =
                store[url.host]?.filter { it.matches(url) }.orEmpty()
        }
        return base.newBuilder().cookieJar(ephemeralJar).build()
    }
}

object LiveHostExtractors {
    fun defaultList(): List<CoreVideoExtractor> = listOf(
        MorenciusExtractor(),
        PuterinExtractor(),
        ByseSpaExtractor(),
    )
}
