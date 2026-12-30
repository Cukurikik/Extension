package com.hutatsu.extension.anime.aniwatchws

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

class AniWatchWsExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "aniwatchws",
        name = "AniWatch (ws)",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "AniWatch (aniwatch.ws) catalog/search/details provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(AniWatchWsSource(client))
}

private class AniWatchWsSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "aniwatchws",
        name = "AniWatch (ws)",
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
            if (!resp.isSuccessful) error("AniWatch (ws) HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseItems(html: String): List<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        val seen = mutableSetOf<String>()
        return doc.select("a[href*=aniwatch.ws/watch/]").mapNotNull { el ->
            val url = el.absUrl("href").substringBefore('?').substringBefore('#')
            val slug = url.substringAfter("aniwatch.ws/watch/").trim('/')
            if (slug.isBlank() || !seen.add(slug)) return@mapNotNull null
            val img = el.selectFirst("img")
            val cover = img?.absUrl("data-src")?.ifBlank { null } ?: img?.absUrl("src")?.ifBlank { null }
            val title = el.text().trim().ifBlank { slug.replace(Regex("-\\d+$"), "").replace('-', ' ') }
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
        val items = parseItems(fetchHtml("$BASE_URL/browse?sort=popularity"))
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = query.trim()
        if (q.isEmpty()) return PagedResult(items = emptyList(), page = page, hasNextPage = false)
        val enc = URLEncoder.encode(q, "UTF-8")
        val items = parseItems(fetchHtml("$BASE_URL/search?keyword=$enc"))
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val fullUrl = if (url.startsWith("http")) url else "$BASE_URL/${url.trimStart('/')}"
        val doc = Jsoup.parse(fetchHtml(fullUrl), BASE_URL)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        val cover = doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
        val desc = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.ifBlank { null }
        val slug = itemId.ifBlank { fullUrl.removePrefix("$BASE_URL/watch/").trim('/') }
        return MediaDetails(
            sourceId = info.id,
            id = slug,
            title = title.ifBlank { slug.replace(Regex("-\\d+$"), "").replace('-', ' ') },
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
        val items = doc.select("a[data-episode-number], a[href*=?ep=]").mapNotNull { el ->
            val epUrl = el.absUrl("href").substringBefore('#')
            if (epUrl.isBlank() || !seen.add(epUrl)) return@mapNotNull null
            val numAttr = el.attr("data-episode-number").trim().toDoubleOrNull()
            val num = numAttr ?: Regex("ep=(\\d+)").find(epUrl)?.groupValues?.get(1)?.toDoubleOrNull()
            val title = el.attr("title").trim()
                .ifBlank { el.text().trim() }
                .ifBlank { num?.let { "Episode ${it.toInt()}" } ?: "Episode" }
            val epId = Regex("ep=(\\d+)").find(epUrl)?.groupValues?.get(1)
                ?: "$itemId-ep-${num?.toInt() ?: seen.size}"
            EpisodeItem(
                id = epId,
                title = title,
                url = epUrl,
                number = num,
            )
        }.sortedBy { it.number ?: Double.MAX_VALUE }
        return if (items.isNotEmpty()) {
            items
        } else {
            listOf(EpisodeItem(id = "$itemId-ep-1", title = "Episode 1", url = fullUrl, number = 1.0))
        }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://aniwatch.ws"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
