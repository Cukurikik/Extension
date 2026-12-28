package eu.kanade.tachiyomi.animeextension.lib.extractor

import eu.kanade.tachiyomi.animeextension.lib.ExtensionUtils
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

data class ExtractedSubtitle(
    val url: String,
    val lang: String,
)

data class ExtractedStream(
    val url: String,
    val quality: String,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<ExtractedSubtitle> = emptyList(),
)

interface VideoExtractor {
    fun canHandle(url: String): Boolean

    fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): List<ExtractedStream>
}

object MediaParser {

    private val DIRECT_MEDIA_REGEX = Regex(
        """https?://[^\s"'<>\\)]+?\.(?:m3u8|mp4)(?:\?[^\s"'<>\\)]*)?""",
        RegexOption.IGNORE_CASE,
    )

    private val JS_SOURCE_URL_REGEX = Regex(
        """(?:"?(?:file|src|source|hls|url)"?\s*:\s*["'])((?:https?:)?//[^"'\\]+?\.(?:m3u8|mp4)(?:\?[^"'\\]*)?)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val ATOB_REGEX = Regex("""atob\(["']([A-Za-z0-9+/=]{16,})["']\)""")

    private val SUBTITLE_JS_REGEX = Regex(
        """\{[^{}]*"?file"?\s*:\s*["']((?:https?:)?//[^"']+?\.(?:vtt|srt)[^"']*)["'][^{}]*?"?(?:label|lang)"?\s*:\s*["']([^"']+)["'][^{}]*\}""",
        RegexOption.IGNORE_CASE,
    )

    private val RESOLUTION_REGEX = Regex("""RESOLUTION=\d+x(\d+)""", RegexOption.IGNORE_CASE)
    private val QUALITY_NUMBER_REGEX = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)

    fun isDirectMediaUrl(url: String): Boolean {
        val clean = url.substringBefore("?").substringBefore("#").lowercase()
        return clean.endsWith(".m3u8") || clean.endsWith(".mp4")
    }

    fun extractIframeCandidates(html: String, pageUrl: String): List<String> {
        val doc = Jsoup.parse(html, pageUrl)
        val raw = mutableListOf<String>()

        doc.select("iframe[src], iframe[data-src], iframe[data-lazy-src]").forEach { el ->
            el.attr("src").takeIf { it.isNotBlank() }?.let(raw::add)
            el.attr("data-src").takeIf { it.isNotBlank() }?.let(raw::add)
            el.attr("data-lazy-src").takeIf { it.isNotBlank() }?.let(raw::add)
        }
        doc.select("[data-embed], [data-video], [data-player], [data-iframe]").forEach { el ->
            listOf("data-embed", "data-video", "data-player", "data-iframe").forEach { attr ->
                val value = el.attr(attr).trim()
                if (value.isNotEmpty()) {
                    if (value.contains("<iframe", ignoreCase = true)) {
                        raw.addAll(extractIframeCandidates(value, pageUrl))
                    } else {
                        raw.add(value)
                    }
                }
            }
        }
        // Check base64-encoded iframe HTML snippets inside scripts
        ATOB_REGEX.findAll(html).forEach { match ->
            val decoded = JsUnpacker.decodeBase64(match.groupValues[1]) ?: return@forEach
            if (decoded.contains("<iframe", ignoreCase = true)) {
                raw.addAll(extractIframeCandidates(decoded, pageUrl))
            }
        }

        return raw
            .mapNotNull { ExtensionUtils.normalizeUrl(it, pageUrl) }
            .filterNot { ExtensionUtils.isLikelyBlockedEmbed(it) }
            .distinct()
    }

    fun extractSubtitlesFromHtml(html: String, pageUrl: String): List<ExtractedSubtitle> {
        val subs = mutableListOf<ExtractedSubtitle>()
        val doc = Jsoup.parse(html, pageUrl)
        doc.select("track[src]").forEach { track ->
            val url = ExtensionUtils.normalizeUrl(track.attr("src"), pageUrl) ?: return@forEach
            val lang = track.attr("label").ifBlank { track.attr("srclang") }.ifBlank { "Subtitle" }
            subs.add(ExtractedSubtitle(url, lang))
        }
        SUBTITLE_JS_REGEX.findAll(html).forEach { match ->
            val url = ExtensionUtils.normalizeUrl(match.groupValues[1], pageUrl) ?: return@forEach
            val lang = match.groupValues[2].trim().ifBlank { "Subtitle" }
            subs.add(ExtractedSubtitle(url, lang))
        }
        return subs.distinctBy { it.url }
    }

    fun extractDirectMediaFromHtml(
        html: String,
        pageUrl: String,
        referer: String,
        serverLabel: String = "Server",
    ): List<ExtractedStream> {
        val headers = mapOf(
            "Referer" to referer,
            "User-Agent" to ExtensionUtils.DEFAULT_USER_AGENT,
        )
        val subtitles = extractSubtitlesFromHtml(html, pageUrl)
        val urls = linkedSetOf<String>()
        val doc = Jsoup.parse(html, pageUrl)

        doc.select("video[src], video source[src]").forEach { el ->
            ExtensionUtils.normalizeUrl(el.attr("src"), pageUrl)?.let { if (isDirectMediaUrl(it)) urls.add(it) }
        }

        val scanTargets = mutableListOf(html)
        scanTargets.addAll(JsUnpacker.detectAndUnpackAll(html))
        ATOB_REGEX.findAll(html).forEach { match ->
            JsUnpacker.decodeBase64(match.groupValues[1])?.let(scanTargets::add)
        }

        for (blob in scanTargets) {
            val unescaped = blob.replace("\\/", "/")
            JS_SOURCE_URL_REGEX.findAll(unescaped).forEach { match ->
                ExtensionUtils.normalizeUrl(match.groupValues[1], pageUrl)?.let { urls.add(it) }
            }
            DIRECT_MEDIA_REGEX.findAll(unescaped).forEach { match ->
                val url = match.value
                val lower = url.lowercase()
                if (!lower.contains("trailer") && !lower.contains("preview") && !lower.contains("vast")) {
                    urls.add(url)
                }
            }
        }

        return urls.map { url ->
            val kind = if (url.substringBefore("?").endsWith(".m3u8", ignoreCase = true)) "HLS" else "MP4"
            ExtractedStream(
                url = url,
                quality = "$serverLabel ($kind)",
                headers = headers,
                subtitles = subtitles,
            )
        }
    }

    fun parseHlsMasterPlaylist(
        playlistBody: String,
        masterUrl: String,
        headers: Map<String, String>,
        subtitles: List<ExtractedSubtitle> = emptyList(),
        serverLabel: String = "HLS",
    ): List<ExtractedStream> {
        if (!playlistBody.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
            return listOf(
                ExtractedStream(
                    url = masterUrl,
                    quality = "$serverLabel - Auto",
                    headers = headers,
                    subtitles = subtitles,
                ),
            )
        }

        val lines = playlistBody.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val results = mutableListOf<ExtractedStream>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val height = RESOLUTION_REGEX.find(line)?.groupValues?.getOrNull(1)
                val nextUrl = lines.drop(i + 1).firstOrNull { !it.startsWith("#") }
                if (nextUrl != null) {
                    val resolved = ExtensionUtils.normalizeUrl(nextUrl, masterUrl)
                    if (resolved != null) {
                        val label = if (height != null) "$serverLabel - ${height}p" else "$serverLabel - Stream"
                        results.add(
                            ExtractedStream(
                                url = resolved,
                                quality = label,
                                headers = headers,
                                subtitles = subtitles,
                            ),
                        )
                    }
                }
            }
            i++
        }
        return if (results.isEmpty()) {
            listOf(
                ExtractedStream(
                    url = masterUrl,
                    quality = "$serverLabel - Auto",
                    headers = headers,
                    subtitles = subtitles,
                ),
            )
        } else {
            sortStreams(results)
        }
    }

    fun sortStreams(streams: List<ExtractedStream>): List<ExtractedStream> =
        streams.distinctBy { it.url }.sortedByDescending { stream ->
            QUALITY_NUMBER_REGEX.find(stream.quality)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: if (stream.quality.contains("Auto", ignoreCase = true)) 1 else 0
        }
}

data class ExtractionResult(
    val streams: List<ExtractedStream>,
    val triedHosts: List<String>,
    val failedHosts: List<String>,
    val blockedHosts: List<String> = emptyList(),
) {
    fun formatDiagnosticError(sourceName: String): String {
        if (triedHosts.isEmpty()) {
            return "Stream video tidak ditemukan di $sourceName (tidak ada iframe/embed yang terdeteksi; cek Cloudflare, mirror, atau perubahan selector)."
        }
        val parts = mutableListOf<String>()
        if (blockedHosts.isNotEmpty()) {
            parts.add("terhalang Cloudflare: ${blockedHosts.distinct().joinToString(", ")}")
        }
        val remaining = failedHosts.filterNot { it in blockedHosts }.distinct()
        if (remaining.isNotEmpty()) {
            parts.add("host gagal/belum didukung: ${remaining.joinToString(", ")}")
        }
        val detail = if (parts.isEmpty()) {
            "host dicoba: ${triedHosts.distinct().joinToString(", ")}"
        } else {
            parts.joinToString("; ")
        }
        return "Stream video tidak ditemukan di $sourceName ($detail)."
    }
}

class StreamExtractorPipeline(
    private val client: OkHttpClient,
    private val baseHeaders: Headers,
    private val hostExtractors: List<VideoExtractor> = CommonHostExtractors.defaultList(),
    private val maxDepth: Int = 2,
) {
    fun extractFromHtml(html: String, pageUrl: String): List<ExtractedStream> =
        extractWithDiagnostics(html, pageUrl).streams

    fun extractWithDiagnostics(
        html: String,
        pageUrl: String,
        extraCandidates: List<ServerCandidate> = emptyList(),
    ): ExtractionResult {
        val visited = mutableSetOf(pageUrl)
        val collected = mutableListOf<ExtractedStream>()
        val triedHosts = linkedSetOf<String>()
        val failedHosts = linkedSetOf<String>()
        val blockedHosts = linkedSetOf<String>()

        // 1. Direct media inside the page itself
        collected.addAll(
            MediaParser.extractDirectMediaFromHtml(html, pageUrl, pageUrl, "Direct"),
        )

        // 2. Follow explicit server candidates + HTML iframe/data-embed candidates
        val allCandidates = (extraCandidates + PlayerTabResolver.extractServerCandidates(html, pageUrl))
            .distinctBy { it.url }

        for (candidate in allCandidates) {
            val host = hostOf(candidate.url)
            if (host != null) triedHosts.add(host)
            val found = try {
                extractFromUrl(candidate.url, pageUrl, depth = 0, visited = visited)
            } catch (cf: eu.kanade.tachiyomi.animeextension.lib.CloudflareChallengeException) {
                blockedHosts.add(cf.host)
                emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
            if (found.isEmpty()) {
                if (host != null) failedHosts.add(host)
            } else {
                val labeled = found.map { stream ->
                    if (candidate.label.isNotBlank() && candidate.label != "Server" && stream.quality.startsWith("Direct")) {
                        stream.copy(quality = "${candidate.label} - ${stream.quality}")
                    } else {
                        stream
                    }
                }
                collected.addAll(labeled)
            }
        }

        val finalStreams = expandHlsAndSort(collected)
        return ExtractionResult(
            streams = finalStreams,
            triedHosts = triedHosts.toList(),
            failedHosts = if (finalStreams.isEmpty()) failedHosts.toList() else emptyList(),
            blockedHosts = if (finalStreams.isEmpty()) blockedHosts.toList() else emptyList(),
        )
    }

    private fun hostOf(url: String): String? =
        url.substringAfter("://", "")
            .substringBefore("/")
            .substringBefore("?")
            .removePrefix("www.")
            .lowercase()
            .ifBlank { null }

    fun extractFromUrl(
        url: String,
        referer: String,
        depth: Int = 0,
        visited: MutableSet<String> = mutableSetOf(),
    ): List<ExtractedStream> {
        if (depth > maxDepth || !visited.add(url) || ExtensionUtils.isLikelyBlockedEmbed(url)) {
            return emptyList()
        }

        if (MediaParser.isDirectMediaUrl(url)) {
            val headers = mapOf(
                "Referer" to referer,
                "User-Agent" to (baseHeaders["User-Agent"] ?: ExtensionUtils.DEFAULT_USER_AGENT),
            )
            val kind = if (url.substringBefore("?").endsWith(".m3u8", ignoreCase = true)) "HLS" else "MP4"
            return listOf(ExtractedStream(url, "Direct ($kind)", headers))
        }

        val unwrapped = unwrapEncodedEmbedUrl(url)
        if (unwrapped != null && unwrapped != url) {
            val nested = extractFromUrl(unwrapped, referer, depth + 1, visited)
            if (nested.isNotEmpty()) return nested
        }

        val matchingHost = hostExtractors.firstOrNull { it.canHandle(url) }
        if (matchingHost != null) {
            val extracted = try {
                matchingHost.extract(url, referer, client, baseHeaders)
            } catch (cf: eu.kanade.tachiyomi.animeextension.lib.CloudflareChallengeException) {
                throw cf
            } catch (_: Throwable) {
                emptyList()
            }
            if (extracted.isNotEmpty()) return extracted
        }

        val reqHeaders = baseHeaders.newBuilder().set("Referer", referer).build()
        val request = Request.Builder().url(url).headers(reqHeaders).build()
        val body = try {
            client.newCall(request).execute().use { res ->
                if (!res.isSuccessful) null else res.body?.string()
            }
        } catch (cf: eu.kanade.tachiyomi.animeextension.lib.CloudflareChallengeException) {
            throw cf
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        val label = PlayerTabResolver.extractHostLabel(url)

        val streams = MediaParser.extractDirectMediaFromHtml(body, url, url, label).toMutableList()
        if (streams.isEmpty() && depth < maxDepth) {
            val nested = MediaParser.extractIframeCandidates(body, url)
            for (nestedUrl in nested) {
                streams.addAll(extractFromUrl(nestedUrl, url, depth + 1, visited))
            }
        }
        return streams
    }

    private fun expandHlsAndSort(raw: List<ExtractedStream>): List<ExtractedStream> {
        val expanded = mutableListOf<ExtractedStream>()
        for (stream in raw.distinctBy { it.url }) {
            if (stream.url.substringBefore("?").endsWith(".m3u8", ignoreCase = true)) {
                val reqHeaders = Headers.Builder().apply {
                    stream.headers.forEach { (k, v) -> add(k, v) }
                }.build()
                val body = runCatching {
                    client.newCall(Request.Builder().url(stream.url).headers(reqHeaders).build())
                        .execute()
                        .use { if (it.isSuccessful) it.body?.string() else null }
                }.getOrNull()
                if (!body.isNullOrBlank()) {
                    expanded.addAll(
                        MediaParser.parseHlsMasterPlaylist(
                            playlistBody = body,
                            masterUrl = stream.url,
                            headers = stream.headers,
                            subtitles = stream.subtitles,
                            serverLabel = stream.quality.substringBefore(" (").ifBlank { "HLS" },
                        ),
                    )
                    continue
                }
            }
            expanded.add(stream)
        }
        return MediaParser.sortStreams(expanded)
    }

    internal fun unwrapEncodedEmbedUrl(url: String): String? {
        val path = url.substringBefore("?").substringBefore("#")
        val marker = listOf("/stream/v2/", "/stream/embed/").firstOrNull { path.contains(it) } ?: return null
        val token = path.substringAfter(marker).trim('/').substringBefore("/")
        if (token.length < 16) return null
        var current = JsUnpacker.decodeBase64(token)?.trim() ?: return null
        if (current.contains("/stream/v2/")) {
            val innerToken = current.substringAfter("/stream/v2/").substringBefore("?").trim('/')
            JsUnpacker.decodeBase64(innerToken)?.trim()?.let { current = it }
        }
        if (current.startsWith("http://") || current.startsWith("https://")) {
            return current
        }
        if (current.startsWith("{")) {
            val uMatch = Regex(""""u"\s*:\s*"([^"]+)"""").find(current)
            val unescaped = uMatch?.groupValues?.getOrNull(1)?.replace("\\/", "/")?.trim()
            if (!unescaped.isNullOrBlank() && (unescaped.startsWith("http://") || unescaped.startsWith("https://"))) {
                return unescaped
            }
        }
        return null
    }
}
