package com.hutatsu.extension.anime.aniwatchtvby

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

class AniwatchTvByExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "aniwatchtvby",
        name = "AniwatchTV (by)",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "AniwatchTV (aniwatchtv.by) WordPress animestream-child catalog/details/episodes provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(AniwatchTvBySource(client))
}

private class AniwatchTvBySource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "aniwatchtvby",
        name = "AniwatchTV (by)",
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
            if (!resp.isSuccessful) error("AniwatchTV (by) HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseItems(html: String): List<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        val seen = mutableSetOf<String>()
        val fromArticles = doc.select("article").mapNotNull { el ->
            val link = el.selectFirst("a[href*=aniwatchtv.by/]") ?: return@mapNotNull null
            val url = link.absUrl("href").substringBefore('?').substringBefore('#')
            val slug = url.substringAfter("aniwatchtv.by/").trim('/')
            if (slug.isBlank() || !seen.add(slug)) return@mapNotNull null
            val img = el.selectFirst("img")
            val cover = img?.absUrl("src")?.ifBlank { null }
            val title = el.selectFirst("h2, h3")?.text()?.trim()
                ?.ifBlank { slug.removePrefix("anime/").replace('-', ' ') }
                ?: slug.removePrefix("anime/").replace('-', ' ')
            MediaSummary(
                sourceId = info.id,
                id = slug,
                title = title,
                url = url,
                coverUrl = cover,
            )
        }
        if (fromArticles.isNotEmpty()) return fromArticles
        return doc.select("a[href*=aniwatchtv.by/anime/]").mapNotNull { link ->
            val url = link.absUrl("href").substringBefore('?').substringBefore('#')
            val slug = url.substringAfter("aniwatchtv.by/").trim('/')
            if (slug.isBlank() || !seen.add(slug)) return@mapNotNull null
            val title = link.text().trim().ifBlank { slug.removePrefix("anime/").replace('-', ' ') }
            MediaSummary(
                sourceId = info.id,
                id = slug,
                title = title,
                url = url,
                coverUrl = null,
            )
        }
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val path = if (page > 1) "/page/$page/" else "/"
        val items = parseItems(fetchHtml("$BASE_URL$path"))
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
        val items = parseItems(fetchHtml("$BASE_URL$path?s=$enc"))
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
        val numRe = Regex("episode-(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
        return doc.select("a[href*=episode-]").mapNotNull { el ->
            val epUrl = el.absUrl("href").substringBefore('?').substringBefore('#')
            if (!seen.add(epUrl)) return@mapNotNull null
            val slug = epUrl.substringAfter(BASE_URL).trim('/')
            val match = numRe.find(epUrl)
            val num = match?.groupValues?.get(1)?.toDoubleOrNull()
            EpisodeItem(
                id = slug,
                title = num?.let { "Episode $it" } ?: slug,
                url = epUrl,
                number = num,
            )
        }.sortedBy { it.number ?: Double.MAX_VALUE }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://aniwatchtv.by"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
