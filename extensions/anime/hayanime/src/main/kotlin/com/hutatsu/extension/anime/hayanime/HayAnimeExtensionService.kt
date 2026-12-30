package com.hutatsu.extension.anime.hayanime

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

class HayAnimeExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "hayanime",
        name = "HayAnime",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "id",
        description = "HayAnime (hayanime.com) prerendered HTML catalog/details/episodes provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(HayAnimeSource(client))
}

private class HayAnimeSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "hayanime",
        name = "HayAnime",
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
            if (!resp.isSuccessful) error("HayAnime HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseAnimeLinks(html: String): List<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        val seen = mutableSetOf<String>()
        return doc.select("a[href^=/anime/]").mapNotNull { el ->
            val href = el.attr("href").substringBefore('?').substringBefore('#')
            val slug = href.removePrefix("/anime/").trim('/')
            if (slug.isBlank() || !seen.add(slug)) return@mapNotNull null
            val url = el.absUrl("href").substringBefore('?').substringBefore('#')
            val img = el.selectFirst("img")
            val cover = img?.absUrl("src")?.ifBlank { null }
            val title = img?.attr("alt")?.trim()
                ?.ifBlank { el.text().trim() }
                ?.ifBlank { slug.replace('-', ' ') }
                ?: slug.replace('-', ' ')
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
        val items = parseAnimeLinks(fetchHtml("$BASE_URL/"))
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return PagedResult(items = emptyList(), page = page, hasNextPage = false)
        val enc = URLEncoder.encode(q, "UTF-8")
        val items = parseAnimeLinks(fetchHtml("$BASE_URL/daftar-anime?q=$enc"))
        val filtered = items.filter {
            it.title.lowercase().contains(q) || it.id.lowercase().contains(q)
        }
        return PagedResult(items = filtered.ifEmpty { items }, page = page, hasNextPage = false)
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val fullUrl = if (url.startsWith("http")) url else "$BASE_URL/${url.trimStart('/')}"
        val doc = Jsoup.parse(fetchHtml(fullUrl), BASE_URL)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        val cover = doc.selectFirst("meta[property=og:image]")?.attr("content")
            ?.takeIf { it.isNotBlank() }
            ?.let { if (it.startsWith("http")) it else "$BASE_URL/${it.trimStart('/')}" }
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
        val epRe = Regex("""^/watch/[^/?#]+/(\d+(?:\.\d+)?)$""")
        return doc.select("a[href^=/watch/]").mapNotNull { el ->
            val path = el.attr("href").substringBefore('?').substringBefore('#')
            val m = epRe.matchEntire(path) ?: return@mapNotNull null
            val epUrl = el.absUrl("href").substringBefore('?').substringBefore('#')
            if (!seen.add(epUrl)) return@mapNotNull null
            val num = m.groupValues[1].toDoubleOrNull()
            EpisodeItem(
                id = path.trimStart('/'),
                title = "Episode ${m.groupValues[1]}",
                url = epUrl,
                number = num,
            )
        }.sortedBy { it.number ?: Double.MAX_VALUE }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://hayanime.com"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
