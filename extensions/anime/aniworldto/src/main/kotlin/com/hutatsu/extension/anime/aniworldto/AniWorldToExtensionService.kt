package com.hutatsu.extension.anime.aniworldto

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

class AniWorldToExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "aniworldto",
        name = "AniWorld (to)",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "de",
        description = "AniWorld (aniworld.to) German anime SSR catalog/details/episodes provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(AniWorldToSource(client))
}

private class AniWorldToSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "aniworldto",
        name = "AniWorld (to)",
        baseUrl = BASE_URL,
        language = "de",
        category = ExtensionCategory.ANIME,
    )

    private fun fetchHtml(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("AniWorld (to) HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseItems(html: String): List<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        val seen = mutableSetOf<String>()
        return doc.select("a[href^=/anime/]").mapNotNull { el ->
            val href = el.attr("href").substringBefore('?').substringBefore('#')
            if (!href.matches(Regex("^/anime/[a-z0-9-]+$"))) return@mapNotNull null
            val slug = href.removePrefix("/anime/")
            if (!seen.add(slug)) return@mapNotNull null
            val img = el.selectFirst("img")
            val cover = img?.absUrl("data-src")?.ifBlank { null } ?: img?.absUrl("src")?.ifBlank { null }
            val title = el.selectFirst("h2, h3")?.text()?.trim()
                ?.ifBlank { el.text().trim() }
                ?.ifBlank { slug.replace('-', ' ') }
                ?: slug.replace('-', ' ')
            MediaSummary(
                sourceId = info.id,
                id = slug,
                title = title,
                url = "$BASE_URL$href",
                coverUrl = cover,
            )
        }
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val items = parseItems(fetchHtml("$BASE_URL/"))
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return PagedResult(items = emptyList(), page = page, hasNextPage = false)
        val items = parseItems(fetchHtml("$BASE_URL/"))
            .filter { it.title.lowercase().contains(q) || it.id.lowercase().contains(q) }
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val fullUrl = if (url.startsWith("http")) url else "$BASE_URL/${url.trimStart('/')}"
        val doc = Jsoup.parse(fetchHtml(fullUrl), BASE_URL)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        val cover = doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
        val desc = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.ifBlank { null }
        return MediaDetails(
            sourceId = info.id,
            id = itemId.ifBlank { fullUrl.removePrefix("$BASE_URL/anime/").trim('/') },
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
        val re = Regex("/anime/([^/?#]+)/staffel-(\\d+)/episode-(\\d+)")
        return doc.select("a[href*=/staffel-]").mapNotNull { el ->
            val href = el.attr("href").substringBefore('?').substringBefore('#')
            val m = re.find(href) ?: return@mapNotNull null
            if (!seen.add(href)) return@mapNotNull null
            val sNum = m.groupValues[2].toIntOrNull() ?: 1
            val eNum = m.groupValues[3].toDoubleOrNull()
            EpisodeItem(
                id = href.removePrefix("/anime/"),
                title = "Staffel $sNum Episode ${m.groupValues[3]}",
                url = "$BASE_URL$href",
                number = eNum,
            )
        }.sortedBy { it.number ?: Double.MAX_VALUE }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://aniworld.to"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
