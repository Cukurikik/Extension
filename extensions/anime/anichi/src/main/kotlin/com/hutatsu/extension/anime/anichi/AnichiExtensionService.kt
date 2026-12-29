package com.hutatsu.extension.anime.anichi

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

class AnichiExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "anichi",
        name = "Anichi",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "Anichi (anichi.cz, mirrors: anichi.bz, anichi.moe, redirect: anichi.to)",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(AnichiSource(client))
}

private class AnichiSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "anichi",
        name = "Anichi",
        baseUrl = BASE_URL,
        language = "en",
        category = ExtensionCategory.ANIME,
    )

    private fun fetchHtml(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Anichi HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseCards(html: String): List<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        return doc.select("a[href*=/anime/]").mapNotNull { el ->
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
        val items = parseCards(fetchHtml("$BASE_URL/filter?page=$page"))
        return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val items = parseCards(fetchHtml("$BASE_URL/filter?keyword=$encoded&page=$page"))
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
        return doc.select("a[href*=/watch/]").mapIndexed { index, el ->
            val href = el.absUrl("href")
            EpisodeItem(
                id = href,
                title = el.text().trim().ifBlank { "Episode ${index + 1}" },
                url = href,
                number = (index + 1).toDouble(),
            )
        }.distinctBy { it.url }
    }

    // Stream mapper endpoint (mapper.nekostream.site/api/mal/) returns 404; return empty honestly.
    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    companion object {
        private const val BASE_URL = "https://anichi.cz"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
