package com.hutatsu.extension.anime.nontonanimeidmy

import com.hutatsu.extension.api.model.EpisodeItem
import com.hutatsu.extension.api.model.ExtensionCapability
import com.hutatsu.extension.api.model.ExtensionCategory
import com.hutatsu.extension.api.model.ExtensionContract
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

class NontonAnimeIdSource(
    private val client: OkHttpClient = OkHttpClient(),
) : AnimeSource {

    override val info = SourceEntry(
        id = "nontonanimeid-my.id",
        name = "NontonAnimeID (my.id)",
        baseUrl = BASE_URL,
        language = "id",
        category = ExtensionCategory.ANIME,
        nsfw = false,
    )

    private fun fetchHtml(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} $url")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseCards(html: String, page: Int): PagedResult<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        doc.select("script").remove()
        val seen = mutableSetOf<String>()
        val items = doc.select("article.anime-card").mapNotNull { el ->
            val link = el.selectFirst("a[href]") ?: return@mapNotNull null
            val url = link.absUrl("href").ifBlank { return@mapNotNull null }
            if (!seen.add(url)) return@mapNotNull null
            val title = el.selectFirst(".card-title, .title, h2, h3")?.text()?.trim()
                ?: link.attr("title").trim()
                .ifBlank { el.selectFirst("img")?.attr("alt")?.trim().orEmpty() }
            if (title.isBlank()) return@mapNotNull null
            val img = el.selectFirst("img")
            val cover = img?.absUrl("data-src")?.ifBlank { img.absUrl("src") }
            MediaSummary(sourceId = info.id, id = url, title = title, url = url, coverUrl = cover)
        }
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> =
        parseCards(fetchHtml("$BASE_URL/"), page)

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val suffix = if (page > 1) "&page=$page" else ""
        return parseCards(fetchHtml("$BASE_URL/search?q=$q$suffix"), page)
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val target = url.ifBlank { itemId }
        val doc = Jsoup.parse(fetchHtml(target), target)
        val title = doc.selectFirst("h1")?.text()?.trim() ?: doc.title().trim()
        val cover = doc.selectFirst("meta[property=og:image]")?.absUrl("content")
        val desc = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()
        return MediaDetails(
            sourceId = info.id,
            id = target,
            title = title,
            url = target,
            coverUrl = cover,
            description = desc,
        )
    }

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> {
        val target = url.ifBlank { itemId }
        val doc = Jsoup.parse(fetchHtml(target), target)
        val seen = mutableSetOf<String>()
        return doc.select("a[href*=episode], a[href*=ep-], a[href*=watch]").mapIndexedNotNull { idx, el ->
            val eUrl = el.absUrl("href").ifBlank { return@mapIndexedNotNull null }
            if (!seen.add(eUrl)) return@mapIndexedNotNull null
            EpisodeItem(
                id = eUrl,
                title = el.text().trim().ifBlank { "Episode ${idx + 1}" },
                url = eUrl,
                number = (idx + 1).toDouble(),
            )
        }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> {
        val target = url.ifBlank { episodeId }
        val doc = Jsoup.parse(fetchHtml(target), target)
        return doc.select("iframe[src]").mapNotNull { el ->
            val src = el.absUrl("src")
            if (src.isBlank() || src.startsWith("about:blank")) return@mapNotNull null
            val isHls = src.contains(".m3u8", ignoreCase = true)
            val isMp4 = src.contains(".mp4", ignoreCase = true)
            if (!isHls && !isMp4) return@mapNotNull null
            VideoSourceItem(
                url = src,
                quality = "auto",
                isHls = isHls,
                headers = mapOf("Referer" to target),
            )
        }
    }

    companion object {
        const val BASE_URL = "https://www.nontonanimeid.my.id"
        const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}

class NontonAnimeIdExtensionService : HutatsuExtensionService() {
    private val sources by lazy { listOf(NontonAnimeIdSource()) }

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "nontonanimeid-my",
        name = "NontonAnimeID (my.id)",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        apiVersion = ExtensionContract.API_VERSION,
        category = ExtensionCategory.ANIME,
        language = "id",
        description = "Secondary APK extension for www.nontonanimeid.my.id.",
        developer = "Hutatsu",
        nsfw = false,
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
            ExtensionCapability.VIDEO_SOURCES,
        ),
    )

    override fun provideSources(): List<BaseSource> = sources
}
