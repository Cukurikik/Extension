package com.hutatsu.extension.anime.wibustream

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

class WibustreamExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "wibustream",
        name = "Wibustream",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "id",
        description = "Wibustream (wibustream.com) WordPress animestream provider with Blogger MP4 extraction",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
            ExtensionCapability.VIDEO_SOURCES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(WibustreamSource(client))
}

private class WibustreamSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "wibustream",
        name = "Wibustream",
        baseUrl = BASE_URL,
        language = "id",
        category = ExtensionCategory.ANIME,
    )

    private fun fetchHtml(url: String, referer: String = "$BASE_URL/"): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", referer)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Wibustream HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseCards(html: String): List<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        return doc.select("article").mapNotNull { el ->
            val link = el.selectFirst("a[href]") ?: return@mapNotNull null
            val href = link.absUrl("href").ifBlank { return@mapNotNull null }
            val title = link.attr("title").trim()
                .ifBlank { el.selectFirst("h2, h3")?.text()?.trim().orEmpty() }
            if (title.isBlank()) return@mapNotNull null
            val img = el.selectFirst("img")
            val cover = img?.absUrl("data-src")?.ifBlank { img.absUrl("src") }?.ifBlank { null }
            MediaSummary(
                sourceId = info.id,
                id = href.removePrefix(BASE_URL).trim('/'),
                title = title,
                url = href,
                coverUrl = cover,
            )
        }.distinctBy { it.url }
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val suffix = if (page > 1) "page/$page/" else ""
        val items = parseCards(fetchHtml("$BASE_URL/$suffix"))
        return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val prefix = if (page > 1) "/page/$page" else ""
        val items = parseCards(fetchHtml("$BASE_URL$prefix/?s=$encoded"))
        return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val target = url.ifBlank { "$BASE_URL/$itemId" }
        val doc = Jsoup.parse(fetchHtml(target), BASE_URL)
        val title = doc.selectFirst("h1.entry-title, h1")?.text()?.trim().orEmpty().ifBlank { itemId }
        val cover = doc.selectFirst("div.thumb img")?.absUrl("src")?.ifBlank { null }
        val description = doc.selectFirst("div.entry-content")?.text()?.trim()
        return MediaDetails(
            sourceId = info.id,
            id = itemId,
            title = title,
            url = target,
            coverUrl = cover,
            description = description,
        )
    }

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> {
        val target = url.ifBlank { "$BASE_URL/$itemId" }
        val doc = Jsoup.parse(fetchHtml(target), BASE_URL)
        return doc.select("li a[href]")
            .filter { el ->
                val text = el.text() + el.attr("href")
                EPISODE_REGEX.containsMatchIn(text)
            }
            .distinctBy { it.absUrl("href") }
            .mapIndexed { index, el ->
                val href = el.absUrl("href")
                val text = el.text().trim().ifBlank { "Episode ${index + 1}" }
                val num = NUMBER_REGEX.find(text)?.value?.toFloatOrNull() ?: (index + 1).toFloat()
                EpisodeItem(
                    id = href.removePrefix(BASE_URL).trim('/'),
                    number = num,
                    title = text,
                    url = href,
                )
            }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> {
        val target = url.ifBlank { "$BASE_URL/$episodeId" }
        val doc = Jsoup.parse(fetchHtml(target), BASE_URL)
        val sources = mutableListOf<VideoSourceItem>()
        val seen = mutableSetOf<String>()

        for (iframe in doc.select("iframe[src]")) {
            val embedUrl = iframe.absUrl("src")
            if (!embedUrl.contains("blogger.com/video.g")) continue
            val html = runCatching { fetchHtml(embedUrl, referer = "$BASE_URL/") }.getOrNull() ?: continue
            val decoded = unescapeBlogger(html)
            ITAG_URL_REGEX.findAll(decoded).forEach { match ->
                val itag = match.groupValues[1].toIntOrNull()
                val streamUrl = match.groupValues[2]
                if (seen.add(streamUrl)) {
                    sources.add(
                        VideoSourceItem(
                            url = streamUrl,
                            quality = qualityFromItag(itag),
                            container = "mp4",
                            headers = mapOf("Referer" to "https://www.blogger.com/"),
                        ),
                    )
                }
            }
        }
        return sources
    }

    private fun unescapeBlogger(s: String): String = s
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
        .replace("\\u003d", "=", ignoreCase = true)
        .replace("\\u0026", "&", ignoreCase = true)
        .replace("\\/", "/")
        .replace("\\\"", "\"")

    private fun qualityFromItag(itag: Int?): String = when (itag) {
        18 -> "360p"
        22 -> "720p"
        37 -> "1080p"
        59, 78 -> "480p"
        else -> "auto"
    }

    companion object {
        private const val BASE_URL = "https://wibustream.com"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val EPISODE_REGEX = Regex("episode|ep\\b", RegexOption.IGNORE_CASE)
        private val NUMBER_REGEX = Regex("(\\d+(?:\\.\\d+)?)")
        private val ITAG_URL_REGEX = Regex(
            """"itag"\s*:\s*(\d+)\s*,\s*"url"\s*:\s*"(https?://[^"]+googlevideo\.com/videoplayback[^"]+)"""",
            RegexOption.IGNORE_CASE,
        )
    }
}
