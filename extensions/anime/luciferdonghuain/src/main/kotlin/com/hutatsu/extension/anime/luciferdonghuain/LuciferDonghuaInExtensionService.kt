package com.hutatsu.extension.anime.luciferdonghuain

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

class LuciferDonghuaInExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "luciferdonghuain",
        name = "Lucifer Donghua",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "Lucifer Donghua (https://luciferdonghua.in) animestream catalog/search/details/episodes provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(LuciferDonghuaInSource(client))
}

private class LuciferDonghuaInSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "luciferdonghuain",
        name = "Lucifer Donghua",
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
            if (!resp.isSuccessful) error("Lucifer Donghua HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseCards(html: String): List<MediaSummary> {
        val doc = Jsoup.parse(html, BASE_URL)
        val out = mutableListOf<MediaSummary>()
        val seen = HashSet<String>()
        for (article in doc.select("article")) {
            val a = article.selectFirst("a[href]") ?: continue
            val href = a.absUrl("href").ifBlank { continue_placeholder(a.attr("href")) }
            if (href.isBlank() || SKIP_PATHS.any { href.contains(it, ignoreCase = true) }) continue
            if (!seen.add(href)) continue
            val title = a.attr("title").ifBlank {
                article.selectFirst("h2, h3, .tt")?.text().orEmpty()
            }.trim()
            if (title.isBlank()) continue
            val img = article.selectFirst("img")
            val cover = img?.let { it.absUrl("data-src").ifBlank { it.absUrl("src") } }
                ?.takeIf { it.startsWith("http") }
            val id = href.removePrefix(BASE_URL).trim('/')
            if (id.isBlank()) continue
            out.add(
                MediaSummary(
                    sourceId = info.id,
                    id = id,
                    title = title,
                    url = href,
                    coverUrl = cover,
                )
            )
        }
        return out
    }

    private fun continue_placeholder(raw: String): String {
        return if (raw.startsWith("http")) raw else if (raw.startsWith("/")) "$BASE_URL$raw" else ""
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val url = if (page <= 1) "$BASE_URL/" else "$BASE_URL/page/$page/"
        val html = fetchHtml(url)
        val items = parseCards(html)
        val hasNext = html.contains("page/${page + 1}/") || html.contains("class=\"next")
        return PagedResult(items = items, page = page, hasNextPage = hasNext)
    }

    override suspend fun search(query: String, page: Int, filters: Map<String, String>): PagedResult<MediaSummary> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        if (q.isBlank()) return PagedResult(items = emptyList(), page = page, hasNextPage = false)
        val url = if (page <= 1) "$BASE_URL/?s=$q" else "$BASE_URL/page/$page/?s=$q"
        val html = fetchHtml(url)
        val items = parseCards(html)
        val hasNext = html.contains("page/${page + 1}/") || html.contains("class=\"next")
        return PagedResult(items = items, page = page, hasNextPage = hasNext)
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val target = url.takeIf { it.startsWith("http") } ?: "$BASE_URL/${itemId.trim('/')}/"
        val doc = Jsoup.parse(fetchHtml(target), BASE_URL)
        val title = doc.selectFirst("h1.entry-title, h1")?.text()?.trim().orEmpty()
        val cover = doc.selectFirst("div.thumb img")?.let {
            it.absUrl("data-src").ifBlank { it.absUrl("src") }
        }?.takeIf { it.startsWith("http") }
        val desc = doc.selectFirst("div.entry-content, div.synp")?.text()?.trim()
        val genres = doc.select("a[rel=tag]").map { it.text().trim() }.filter { it.isNotBlank() }.distinct()
        return MediaDetails(
            sourceId = info.id,
            id = itemId,
            title = title,
            url = target,
            coverUrl = cover,
            description = desc,
            status = null,
            genres = genres,
        )
    }

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> {
        val target = url.takeIf { it.startsWith("http") } ?: "$BASE_URL/${itemId.trim('/')}/"
        val doc = Jsoup.parse(fetchHtml(target), BASE_URL)
        val out = mutableListOf<EpisodeItem>()
        val seen = HashSet<String>()
        for (a in doc.select("li a[href]")) {
            val href = a.absUrl("href")
            val text = a.text().trim()
            if (href.isBlank() || !seen.add(href)) continue
            if (!Regex("episode|\\bep\\b", RegexOption.IGNORE_CASE).containsMatchIn(text + href)) continue
            val num = Regex("(\\d+(?:\\.\\d+)?)").find(text)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: (out.size + 1).toDouble()
            val epId = href.removePrefix(BASE_URL).trim('/')
            if (epId.isBlank()) continue
            out.add(
                EpisodeItem(
                    id = epId,
                    number = num,
                    title = text.ifBlank { "Episode $num" },
                    url = href,
                )
            )
        }
        return out.sortedBy { it.number ?: Double.MAX_VALUE }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> {
        return emptyList()
    }

    private companion object {
        const val BASE_URL = "https://luciferdonghua.in"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        val SKIP_PATHS = listOf(
            "/category/", "/tag/", "/author/", "/genre/", "/wp-", "/page/",
            "/about", "/contact", "/privacy", "/dmca", "/terms", "/bookmark",
            "/schedule", "/az-list", "/a-z-list", "/premium", "/login", "/register"
        )
    }
}
