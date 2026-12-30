package com.hutatsu.extension.anime.aniwave

import com.hutatsu.extension.api.model.EpisodeItem
import com.hutatsu.extension.api.model.ExtensionCapability
import com.hutatsu.extension.api.model.ExtensionCategory
import com.hutatsu.extension.api.model.ExtensionInfo
import com.hutatsu.extension.api.model.MediaDetails
import com.hutatsu.extension.api.model.MediaSummary
import com.hutatsu.extension.api.model.PagedResult
import com.hutatsu.extension.api.model.SourceEntry
import com.hutatsu.extension.api.model.VideoSourceItem
import com.hutatsu.extension.api.service.HutatsuExtensionService
import com.hutatsu.extension.api.source.AnimeSource
import com.hutatsu.extension.api.source.BaseSource
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URLEncoder

class AniwaveExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "aniwave",
        name = "Aniwave",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "Aniwave (aniwave.si) WordPress dramastream catalog/details/episodes provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
            ExtensionCapability.VIDEO_SOURCES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(AniwaveSource(client))
}

private class AniwaveSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "aniwave",
        name = "Aniwave",
        baseUrl = BASE_URL,
        language = "en",
        category = ExtensionCategory.ANIME,
    )

    private fun fetchHtml(url: String, referer: String = "$BASE_URL/"): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", referer)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Aniwave HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseSeriesLinks(html: String): List<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        val seen = mutableSetOf<String>()
        return doc.select("a[href*=/series/]").mapNotNull { el ->
            val url = el.absUrl("href").substringBefore('?').substringBefore('#')
            if (!url.contains("/series/")) return@mapNotNull null
            val slug = url.substringAfter("/series/").trim('/')
            if (slug.isBlank() || !seen.add(slug)) return@mapNotNull null
            val img = el.selectFirst("img")
            val cover = img?.absUrl("src")?.ifBlank { null }
            val title = el.attr("title").trim()
                .ifBlank { img?.attr("alt")?.trim().orEmpty() }
                .ifBlank { el.text().trim() }
                .ifBlank { slug.replace('-', ' ') }
            MediaSummary(
                sourceId = info.id,
                id = slug,
                title = title,
                url = url,
                coverUrl = cover,
            )
        }
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val path = if (page > 1) "/page/$page/" else "/"
        val items = parseSeriesLinks(fetchHtml("$BASE_URL$path"))
        return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = query.trim()
        if (q.isEmpty()) return PagedResult(items = emptyList(), page = page, hasNextPage = false)
        val enc = URLEncoder.encode(q, "UTF-8")
        val path = if (page > 1) "/page/$page/" else "/"
        val items = parseSeriesLinks(fetchHtml("$BASE_URL$path?s=$enc"))
        return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val fullUrl = if (url.startsWith("http")) url else "$BASE_URL/${url.trimStart('/')}"
        val doc = Jsoup.parse(fetchHtml(fullUrl), BASE_URL)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        val cover = doc.selectFirst("meta[property=og:image]")?.attr("content")
            ?.takeIf { it.isNotBlank() }
        val desc = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.ifBlank { null }
        return MediaDetails(
            sourceId = info.id,
            id = itemId.ifBlank { fullUrl.removePrefix(BASE_URL).trim('/') },
            title = title,
            url = fullUrl,
            coverUrl = cover,
            description = desc,
            status = null,
            genres = emptyList(),
        )
    }

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> {
        val fullUrl = if (url.startsWith("http")) url else "$BASE_URL/${url.trimStart('/')}"
        val doc = Jsoup.parse(fetchHtml(fullUrl), BASE_URL)
        val seen = mutableSetOf<String>()
        val numRe = Regex("""episode-(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
        return doc.select("a[href*=episode]").mapNotNull { el ->
            val epUrl = el.absUrl("href").substringBefore('?').substringBefore('#')
            if (epUrl.contains("/series/") || !seen.add(epUrl)) return@mapNotNull null
            val num = numRe.find(epUrl)?.groupValues?.get(1)?.toDoubleOrNull()
            EpisodeItem(
                id = epUrl.removePrefix(BASE_URL).trim('/'),
                title = num?.let { "Episode $it" } ?: el.text().trim().ifBlank { "Episode" },
                url = epUrl,
                number = num,
            )
        }.sortedBy { it.number ?: Double.MAX_VALUE }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> {
        val fullUrl = if (url.startsWith("http")) url else "$BASE_URL/${url.trimStart('/')}"
        val html = fetchHtml(fullUrl)
        val doc = Jsoup.parse(html, BASE_URL)
        val embedUrls = linkedSetOf<String>()
        doc.select("iframe[src]").forEach { el ->
            val src = el.attr("src").trim()
            if (src.startsWith("http")) embedUrls.add(src)
        }
        val srcRe = Regex("""src=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
        doc.select("option[value]").forEach { el ->
            val value = el.attr("value").trim()
            if (value.startsWith("http")) {
                embedUrls.add(value)
            } else if (value.length > 16) {
                runCatching {
                    val decoded = String(android.util.Base64.decode(value, android.util.Base64.DEFAULT), Charsets.UTF_8)
                    srcRe.find(decoded)?.groupValues?.get(1)?.let { embedUrls.add(it) }
                }
            }
        }
        val out = mutableListOf<VideoSourceItem>()
        val seenUrls = mutableSetOf<String>()
        embedUrls.filter { it.contains("blogger.com/video.g", ignoreCase = true) }.forEach { embedUrl ->
            runCatching { fetchHtml(embedUrl, referer = "$BASE_URL/") }.getOrNull()?.let { embedHtml ->
                val decoded = unescapeBlogger(embedHtml)
                val itagRe = Regex(""""itag"\s*:\s*(\d+)\s*,\s*"url"\s*:\s*"(https?://[^"]+googlevideo\.com/videoplayback[^"]+)"""", RegexOption.IGNORE_CASE)
                itagRe.findAll(decoded).forEach { m ->
                    val videoUrl = m.groupValues[2]
                    if (seenUrls.add(videoUrl)) {
                        out.add(
                            VideoSourceItem(
                                url = videoUrl,
                                quality = qualityFromItag(m.groupValues[1]),
                                isHls = false,
                                headers = mapOf("Referer" to "https://www.blogger.com/"),
                            ),
                        )
                    }
                }
                if (out.isEmpty()) {
                    val urlRe = Regex(""""(https?://[^"]+googlevideo\.com/videoplayback[^"]+)"""", RegexOption.IGNORE_CASE)
                    urlRe.findAll(decoded).forEach { m ->
                        val videoUrl = m.groupValues[1]
                        if (seenUrls.add(videoUrl)) {
                            out.add(
                                VideoSourceItem(
                                    url = videoUrl,
                                    quality = "auto",
                                    isHls = false,
                                    headers = mapOf("Referer" to "https://www.blogger.com/"),
                                ),
                            )
                        }
                    }
                }
            }
        }
        return out
    }

    private fun unescapeBlogger(s: String): String = s
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
        .replace(Regex("""\\u003d""", RegexOption.IGNORE_CASE), "=")
        .replace(Regex("""\\u0026""", RegexOption.IGNORE_CASE), "&")
        .replace(Regex("""\\u003c""", RegexOption.IGNORE_CASE), "<")
        .replace(Regex("""\\u003e""", RegexOption.IGNORE_CASE), ">")
        .replace("\\/", "/")
        .replace("\\\"", "\"")

    private fun qualityFromItag(itag: String): String = when (itag.toIntOrNull()) {
        18 -> "360p"
        22 -> "720p"
        37 -> "1080p"
        59, 78 -> "480p"
        else -> "auto"
    }

    private companion object {
        const val BASE_URL = "https://aniwave.si"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
