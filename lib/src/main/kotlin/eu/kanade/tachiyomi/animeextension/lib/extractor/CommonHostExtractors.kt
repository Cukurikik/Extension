package eu.kanade.tachiyomi.animeextension.lib.extractor

import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.random.Random

/**
 * Reusable extractors for embed hosts commonly seen behind Indonesian & anime streaming sites.
 */
object CommonHostExtractors {
    fun defaultList(): List<VideoExtractor> = listOf(
        StreamWishFamilyExtractor(),
        FilemoonExtractor(),
        DoodExtractor(),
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
        val nestedBody = client.newCall(Request.Builder().url(nested).headers(baseHeaders.newBuilder().set("Referer", url).build()).build())
            .execute()
            .use { if (it.isSuccessful) it.body?.string() else null }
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
                    "User-Agent" to (baseHeaders["User-Agent"] ?: ""),
                ),
            ),
        )
    }
}
