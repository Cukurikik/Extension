package com.hutatsu.extension.movie.kitanonton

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
import com.hutatsu.extension.api.source.BaseSource
import com.hutatsu.extension.api.source.MovieSource
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URLEncoder

class KitaNontonSource(
    private val client: OkHttpClient = OkHttpClient(),
) : MovieSource {

    override val info = SourceEntry(
        id = "kitanonton.id",
        name = "KitaNonton",
        baseUrl = BASE_URL,
        language = "id",
        category = ExtensionCategory.MOVIE,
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
        val seen = mutableSetOf<String>()
        val items = doc.select("div.ml-item, article.item-movie").mapNotNull { el ->
            val link = el.selectFirst("a[href]") ?: return@mapNotNull null
            val url = link.absUrl("href").ifBlank { return@mapNotNull null }
            if (!seen.add(url)) return@mapNotNull null
            val title = link.attr("title").trim()
                .ifBlank { el.selectFirst("h2, h3, h4")?.text()?.trim().orEmpty() }
                .ifBlank { el.selectFirst("img")?.attr("alt")?.trim().orEmpty() }
            if (title.isBlank()) return@mapNotNull null
            val img = el.selectFirst("img")
            val cover = img?.absUrl("data-original")
                ?.ifBlank { img.absUrl("data-src") }
                ?.ifBlank { img.absUrl("src") }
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
        val path = if (page > 1) "/page/$page/" else "/"
        return parseCards(fetchHtml("$BASE_URL$path?s=$q"), page)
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
        return listOf(EpisodeItem(id = target, title = "Play", url = target, number = 1.0))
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
        const val BASE_URL = "https://kitanonton2.living"
        const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}

class KitaNontonExtensionService : HutatsuExtensionService() {
    private val sources by lazy { listOf(KitaNontonSource()) }

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "kitanonton",
        name = "KitaNonton",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        apiVersion = ExtensionContract.API_VERSION,
        category = ExtensionCategory.MOVIE,
        language = "id",
        description = "Secondary APK extension for kitanonton2.living (indoxxi theme).",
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
