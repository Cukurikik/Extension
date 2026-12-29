package eu.kanade.tachiyomi.animeextension.lib.extractor

import eu.kanade.tachiyomi.animeextension.lib.CloudflareChallengeException
import eu.kanade.tachiyomi.animeextension.lib.ExtensionUtils
import id.cukurikik.core.extractor.CoreVideoExtractor
import id.cukurikik.core.extractor.LiveHostExtractors
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.random.Random

private class CoreExtractorAdapter(
    private val delegate: CoreVideoExtractor,
) : VideoExtractor {
    override fun canHandle(url: String): Boolean = delegate.canHandle(url)

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): List<ExtractedStream> {
        val result = delegate.extract(url, referer, client, baseHeaders)
        if (result.streams.isNotEmpty()) {
            return result.streams.map { stream ->
                ExtractedStream(
                    url = stream.url,
                    quality = stream.quality,
                    headers = stream.headers,
                    subtitles = stream.subtitles.map { ExtractedSubtitle(it.url, it.language) },
                )
            }
        }
        val challenge = result.challenge
        if (challenge != null && challenge.reason.contains("Cloudflare", ignoreCase = true)) {
            throw CloudflareChallengeException(challenge.host, challenge.statusCode)
        }
        return emptyList()
    }
}

/**
 * Reusable extractors for embed hosts commonly seen behind Indonesian & anime streaming sites.
 */
object CommonHostExtractors {
    fun defaultList(): List<VideoExtractor> =
        LiveHostExtractors.defaultList().map(::CoreExtractorAdapter) + listOf(
            StreamWishFamilyExtractor(),
            FilemoonExtractor(),
            DoodExtractor(),
            MixdropExtractor(),
            StreamtapeExtractor(),
            VoeExtractor(),
            LuluvdoExtractor(),
        )
}

class StreamWishFamilyExtractor : VideoExtractor {

    private val hosts = listOf(
        "streamwish",
        "wishfast",
        "wishembed",
        "strwish",
        "awish",
        "dwish",
        "vidhide",
        "filelions",
        "flaswish",
        "sfastwish",
        "cdnwish",
    )

    override fun canHandle(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return hosts.any { host.contains(it) }
    }

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): List<ExtractedStream> {
        val reqHeaders = baseHeaders.newBuilder().set("Referer", referer).build()
        val body = client.newCall(Request.Builder().url(url).headers(reqHeaders).build())
            .execute()
            .use { if (it.isSuccessful) it.body?.string() else null }
            ?: return emptyList()
        return MediaParser.extractDirectMediaFromHtml(body, url, url, "StreamWish")
    }
}

class FilemoonExtractor : VideoExtractor {

    private val hosts = listOf("filemoon", "moonplayer", "fmoon", "bysedikamoum")

    override fun canHandle(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return hosts.any { host.contains(it) }
    }

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): List<ExtractedStream> {
        val reqHeaders = baseHeaders.newBuilder().set("Referer", referer).build()
        val body = client.newCall(Request.Builder().url(url).headers(reqHeaders).build())
            .execute()
            .use { if (it.isSuccessful) it.body?.string() else null }
            ?: return emptyList()
        val direct = MediaParser.extractDirectMediaFromHtml(body, url, url, "Filemoon")
        if (direct.isNotEmpty()) return direct
        val nested = MediaParser.extractIframeCandidates(body, url).firstOrNull() ?: return emptyList()
        val nestedBody = client.newCall(
            Request.Builder().url(nested).headers(baseHeaders.newBuilder().set("Referer", url).build()).build(),
        ).execute().use { if (it.isSuccessful) it.body?.string() else null }
            ?: return emptyList()
        return MediaParser.extractDirectMediaFromHtml(nestedBody, nested, nested, "Filemoon")
    }
}

class DoodExtractor : VideoExtractor {

    private val hosts = listOf("dood", "d000d", "d0o0d", "ds2play", "doods", "dooood", "dooodster", "myvidplay")
    private val passMd5Regex = Regex("""/pass_md5/[^'"]+""")
    private val tokenRegex = Regex("""token=([a-zA-Z0-9]+)""")
    private val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    override fun canHandle(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return hosts.any { host.contains(it) }
    }

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): List<ExtractedStream> {
        val reqHeaders = baseHeaders.newBuilder().set("Referer", referer).build()
        val responseBody = client.newCall(Request.Builder().url(url).headers(reqHeaders).build())
            .execute()
            .use { res ->
                if (!res.isSuccessful) return@use null
                res.request.url to (res.body?.string().orEmpty())
            } ?: return emptyList()

        val (finalUrl, html) = responseBody
        val origin = finalUrl.resolve("/")?.toString() ?: "${finalUrl.scheme}://${finalUrl.host}/"
        val md5Path = passMd5Regex.find(html)?.value ?: return emptyList()
        val md5Url = finalUrl.resolve(md5Path) ?: return emptyList()
        val token = tokenRegex.find(html)?.groupValues?.getOrNull(1)
            ?: md5Path.substringAfterLast("/")

        val doodHeaders = baseHeaders.newBuilder().set("Referer", finalUrl.toString()).build()
        val prefix = client.newCall(Request.Builder().url(md5Url).headers(doodHeaders).build())
            .execute()
            .use { if (it.isSuccessful) it.body?.string()?.trim() else null }
            ?.takeIf { it.startsWith("http") }
            ?: return emptyList()

        val randomSuffix = buildString(10) { repeat(10) { append(chars[Random.nextInt(chars.length)]) } }
        val expiry = System.currentTimeMillis()
        val videoUrl = "$prefix$randomSuffix?token=$token&expiry=$expiry"
        return listOf(
            ExtractedStream(
                url = videoUrl,
                quality = "DoodStream (MP4)",
                headers = mapOf(
                    "Referer" to origin,
                    "User-Agent" to (baseHeaders["User-Agent"] ?: ExtensionUtils.DEFAULT_USER_AGENT),
                ),
            ),
        )
    }
}

class MixdropExtractor : VideoExtractor {

    private val hosts = listOf("mixdrop", "mixdroop", "m1xdrop", "mdy48tn97", "mdzsmutpcvykb")
    private val wurlRegex = Regex("""MDCore\.wurl\s*=\s*["']([^"']+)["']""")

    override fun canHandle(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return hosts.any { host.contains(it) }
    }

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): List<ExtractedStream> {
        val reqHeaders = baseHeaders.newBuilder().set("Referer", referer).build()
        val html = client.newCall(Request.Builder().url(url).headers(reqHeaders).build())
            .execute()
            .use { if (it.isSuccessful) it.body?.string() else null }
            ?: return emptyList()

        val blobs = listOf(html) + JsUnpacker.detectAndUnpackAll(html)
        val rawWurl = blobs.firstNotNullOfOrNull { wurlRegex.find(it)?.groupValues?.getOrNull(1) }
            ?: return emptyList()
        val videoUrl = ExtensionUtils.normalizeUrl(rawWurl, url) ?: return emptyList()
        val origin = url.toHttpUrlOrNull()?.resolve("/")?.toString() ?: referer
        return listOf(
            ExtractedStream(
                url = videoUrl,
                quality = "Mixdrop (MP4)",
                headers = mapOf(
                    "Referer" to origin,
                    "User-Agent" to (baseHeaders["User-Agent"] ?: ExtensionUtils.DEFAULT_USER_AGENT),
                ),
            ),
        )
    }
}

class StreamtapeExtractor : VideoExtractor {

    private val hosts = listOf("streamtape", "strtape", "shavetape", "stapewithadblock", "tapecontent")
    private val linkRegex = Regex(
        """getElementById\(['"](?:robot|bot|ideoo)link['"]\)\.innerHTML\s*=\s*['"]([^'"]+)['"]\s*\+\s*\(['"]([^'"]+)['"]\)(?:\.substring\((\d+)\))?""",
    )

    override fun canHandle(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return hosts.any { host.contains(it) }
    }

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): List<ExtractedStream> {
        val reqHeaders = baseHeaders.newBuilder().set("Referer", referer).build()
        val html = client.newCall(Request.Builder().url(url).headers(reqHeaders).build())
            .execute()
            .use { if (it.isSuccessful) it.body?.string() else null }
            ?: return emptyList()

        val match = linkRegex.find(html) ?: return emptyList()
        val prefix = match.groupValues[1]
        val suffixRaw = match.groupValues[2]
        val cut = match.groupValues[3].toIntOrNull() ?: 0
        val suffix = if (cut in 0 until suffixRaw.length) suffixRaw.substring(cut) else suffixRaw
        val videoUrl = ExtensionUtils.normalizeUrl("$prefix$suffix&stream=1", url) ?: return emptyList()
        return listOf(
            ExtractedStream(
                url = videoUrl,
                quality = "Streamtape (MP4)",
                headers = mapOf(
                    "Referer" to url,
                    "User-Agent" to (baseHeaders["User-Agent"] ?: ExtensionUtils.DEFAULT_USER_AGENT),
                ),
            ),
        )
    }
}

class VoeExtractor : VideoExtractor {

    private val hosts = listOf("voe.sx", "voe-unblock", "yodels", "audaciousdefaulthouse")
    private val redirectRegex = Regex("""window\.location\.href\s*=\s*['"](https?://[^'"]+)['"]""")
    private val hlsRegex = Regex("""['"]hls['"]\s*:\s*['"]([^'"]+)['"]""")
    private val mp4Regex = Regex("""['"]mp4['"]\s*:\s*['"]([^'"]+)['"]""")

    override fun canHandle(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return hosts.any { host.contains(it) }
    }

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): List<ExtractedStream> {
        val reqHeaders = baseHeaders.newBuilder().set("Referer", referer).build()
        var currentUrl = url
        var html = client.newCall(Request.Builder().url(currentUrl).headers(reqHeaders).build())
            .execute()
            .use { if (it.isSuccessful) it.body?.string() else null }
            ?: return emptyList()

        redirectRegex.find(html)?.groupValues?.getOrNull(1)?.let { redirectTarget ->
            currentUrl = redirectTarget
            html = client.newCall(
                Request.Builder().url(currentUrl).headers(baseHeaders.newBuilder().set("Referer", url).build()).build(),
            ).execute().use { if (it.isSuccessful) it.body?.string() else null }
                ?: return emptyList()
        }

        val headers = mapOf(
            "Referer" to currentUrl,
            "User-Agent" to (baseHeaders["User-Agent"] ?: ExtensionUtils.DEFAULT_USER_AGENT),
        )
        val streams = mutableListOf<ExtractedStream>()

        hlsRegex.find(html)?.groupValues?.getOrNull(1)?.let { raw ->
            val decoded = decodeIfBase64Url(raw)
            ExtensionUtils.normalizeUrl(decoded, currentUrl)?.let {
                streams.add(ExtractedStream(it, "VOE (HLS)", headers))
            }
        }
        mp4Regex.find(html)?.groupValues?.getOrNull(1)?.let { raw ->
            val decoded = decodeIfBase64Url(raw)
            ExtensionUtils.normalizeUrl(decoded, currentUrl)?.let {
                streams.add(ExtractedStream(it, "VOE (MP4)", headers))
            }
        }
        if (streams.isNotEmpty()) return streams
        return MediaParser.extractDirectMediaFromHtml(html, currentUrl, currentUrl, "VOE")
    }

    private fun decodeIfBase64Url(raw: String): String {
        if (raw.startsWith("http") || raw.startsWith("//")) return raw
        return JsUnpacker.decodeBase64(raw)?.takeIf { it.startsWith("http") } ?: raw
    }
}

class LuluvdoExtractor : VideoExtractor {

    private val hosts = listOf("luluvdo", "lulustream", "luluvid", "lulu.st")

    override fun canHandle(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return hosts.any { host.contains(it) }
    }

    override fun extract(
        url: String,
        referer: String,
        client: OkHttpClient,
        baseHeaders: Headers,
    ): List<ExtractedStream> {
        val reqHeaders = baseHeaders.newBuilder().set("Referer", referer).build()
        val body = client.newCall(Request.Builder().url(url).headers(reqHeaders).build())
            .execute()
            .use { if (it.isSuccessful) it.body?.string() else null }
            ?: return emptyList()
        return MediaParser.extractDirectMediaFromHtml(body, url, url, "Luluvdo")
    }
}
