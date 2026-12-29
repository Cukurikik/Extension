package com.hutatsu.extension.anime.arnime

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

class ArnimeExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "arnime",
        name = "Arnime",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "id",
        description = "Arnime (arnime.my.id) Next.js SSR catalog provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
            ExtensionCapability.VIDEO_SOURCES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(ArnimeSource(client))
}

private class ArnimeSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "arnime",
        name = "Arnime",
        baseUrl = BASE_URL,
        language = "id",
        category = ExtensionCategory.ANIME,
    )

    private fun fetchHtml(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Arnime HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseCards(html: String): List<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        return doc.select("a[href^=/anime/]").mapNotNull { el ->
            val href = el.absUrl("href").ifBlank { return@mapNotNull null }
            val title = el.selectFirst("img")?.attr("alt")?.trim().orEmpty()
                .ifBlank { el.text().trim() }
            if (title.isBlank()) return@mapNotNull null
            val cover = el.selectFirst("img")?.absUrl("src")?.ifBlank { null }
            MediaSummary(
                sourceId = info.id,
                id = href.substringAfter("/anime/").substringBefore("?").substringBefore("#"),
                title = title,
                url = href,
                coverUrl = cover,
            )
        }.distinctBy { it.url }
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val items = parseCards(fetchHtml("$BASE_URL/"))
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val items = parseCards(fetchHtml("$BASE_URL/search?q=$encoded&page=$page"))
        return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val target = url.ifBlank { "$BASE_URL/anime/$itemId" }
        val doc = Jsoup.parse(fetchHtml(target), BASE_URL)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty().ifBlank { itemId }
        val cover = doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null }
        val description = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()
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
        val target = url.ifBlank { "$BASE_URL/anime/$itemId" }
        val doc = Jsoup.parse(fetchHtml(target), BASE_URL)
        return doc.select("a[href^=/watch/]").mapIndexed { index, el ->
            val href = el.absUrl("href")
            EpisodeItem(
                id = href,
                title = el.text().trim().ifBlank { "Watch $itemId" },
                url = href,
                number = (index + 1).toDouble(),
            )
        }.distinctBy { it.url }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> {
        val target = url.ifBlank { "$BASE_URL$episodeId" }
        val html = fetchHtml(target)
            .replace("\\\"", "\"")
            .replace("\\u0026", "&", ignoreCase = true)
            .replace("&amp;", "&")
        val headers = mapOf("Referer" to "$BASE_URL/", "User-Agent" to USER_AGENT)
        val out = mutableListOf<VideoSourceItem>()
        val seen = mutableSetOf<String>()

        val blockRegex = Regex(""""([A-Za-z0-9 _-]+)","type":"direct_video","sources":\[([^\]]+)]""")
        val srcRegex = Regex(""""quality":"([^"]+)","url":"(https?://[^"]+)"""")
        for (block in blockRegex.findAll(html)) {
            val serverLabel = block.groupValues[1].trim()
            val srcBlock = block.groupValues[2]
            for (src in srcRegex.findAll(srcBlock)) {
                val quality = src.groupValues[1]
                val streamUrl = src.groupValues[2]
                if (streamUrl.isBlank() || !seen.add(streamUrl)) continue
                out.add(
                    VideoSourceItem(
                        url = streamUrl,
                        quality = "$serverLabel $quality".trim(),
                        isHls = false,
                        headers = headers,
                    ),
                )
            }
        }

        if (out.isEmpty()) {
            val fallbackRegex = Regex("""(https?://cdn[^"'\s<>]+/storage/stream/[^"'\s<>]+)""")
            val qRegex = Regex("""[?&]q=([^&]+)""")
            for (match in fallbackRegex.findAll(html)) {
                val streamUrl = match.groupValues[1]
                if (!seen.add(streamUrl)) continue
                val q = qRegex.find(streamUrl)?.groupValues?.get(1) ?: "auto"
                out.add(
                    VideoSourceItem(
                        url = streamUrl,
                        quality = "ARNIME $q",
                        isHls = false,
                        headers = headers,
                    ),
                )
            }
        }

        return out
    }

    companion object {
        private const val BASE_URL = "https://arnime.my.id"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
