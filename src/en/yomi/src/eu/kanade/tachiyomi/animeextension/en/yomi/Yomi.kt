package eu.kanade.tachiyomi.animeextension.en.yomi

import eu.kanade.tachiyomi.animeextension.lib.BaseParsedAnimeSource
import eu.kanade.tachiyomi.animeextension.lib.ExtensionUtils
import eu.kanade.tachiyomi.animeextension.lib.extractor.PlayerTabResolver
import eu.kanade.tachiyomi.animeextension.lib.extractor.StreamExtractorPipeline
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

class Yomi : BaseParsedAnimeSource() {

    companion object {
        const val DEFAULT_BASE_URL = "https://yomi.to"
    }

    override val name = "Yomi"
    override val defaultBaseUrl = DEFAULT_BASE_URL
    override val lang = "en"
    override val supportsLatest = true

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun popularAnimeSelector() = "main a[href^='/anime/']:has(img), article a[href^='/anime/']:has(img)"

    override fun fallbackAnimeSelectors() = listOf("a[href*='/anime/']:has(img)", "article:has(a[href] img)")

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/browse?sort=popular&page=$page", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = if (element.tagName() == "a") element else element.selectFirst("a[href]") ?: return SAnime.create()
        val img = element.selectFirst("img")
        val rawTitle = link.attr("title")
            .ifBlank { element.selectFirst("h2, h3, span")?.text().orEmpty() }
            .ifBlank { img?.attr("alt").orEmpty() }
            .ifBlank { link.text().trim() }
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = rawTitle.trim()
            thumbnail_url = ExtensionUtils.cleanImageUrl(img, baseUrl)
        }
    }

    override fun popularAnimeNextPageSelector() = "a[rel=next], a[aria-label='Next'], nav a:contains(Next)"

    override fun latestUpdatesSelector() = popularAnimeSelector()

    override fun latestUpdatesRequest(page: Int): Request =
        GET("$baseUrl/browse?sort=latest&page=$page", headers)

    override fun latestUpdatesFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun latestUpdatesNextPageSelector() = popularAnimeNextPageSelector()

    override fun searchAnimeSelector() = popularAnimeSelector()

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val cleanQuery = query.trim()
        val sort = filters.filterIsInstance<SortFilter>().firstOrNull()?.selectedValue()
        val url = if (cleanQuery.isEmpty() && !sort.isNullOrBlank()) {
            "$baseUrl/browse".toHttpUrl().newBuilder()
                .addQueryParameter("sort", sort)
                .addQueryParameter("page", page.toString())
                .build()
        } else {
            "$baseUrl/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", cleanQuery)
                .addQueryParameter("page", page.toString())
                .build()
        }
        return GET(url, headers)
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(SortFilter())

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector() = popularAnimeNextPageSelector()

    override fun animeDetailsParse(document: Document): SAnime {
        val meta = ExtensionUtils.parseOgDetails(document, "a[href*='genre']", document.location())
        return ExtensionUtils.applyMeta(
            SAnime.create(),
            meta.copy(title = meta.title.substringBefore(" — ").trim()),
        )
    }

    override fun episodeListSelector() = "a[href*='/watch/']"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val pageUrl = response.request.url.toString()
        val doc = response.use { Jsoup.parse(it.body?.string().orEmpty(), pageUrl) }
        val links = doc.select(episodeListSelector()).distinctBy { it.absUrl("href") }
        if (links.isNotEmpty()) {
            return links.mapIndexed { idx, el ->
                episodeFromElement(el).apply {
                    episode_number = ExtensionUtils.extractEpisodeNumber(name, (idx + 1).toFloat())
                }
            }
        }
        val desc = doc.selectFirst("meta[property=og:description]")?.attr("content").orEmpty()
        val total = Regex("""(\d+)\s+episodes?""", RegexOption.IGNORE_CASE)
            .find(desc)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        return (1..total).map { num ->
            SEpisode.create().apply {
                setUrlWithoutDomain("$pageUrl?ep=$num")
                name = "Episode $num"
                episode_number = num.toFloat()
            }
        }.reversed()
    }

    override fun episodeFromElement(element: Element): SEpisode = SEpisode.create().apply {
        setUrlWithoutDomain(element.absUrl("href"))
        name = element.text().trim().ifBlank { "Episode" }
    }

    override fun videoListParse(response: Response): List<Video> {
        val pageUrl = response.request.url.toString()
        val html = response.use { it.body?.string().orEmpty() }
        val servers = PlayerTabResolver.extractServerCandidates(html, pageUrl)
        val result = extractorPipeline.extractWithDiagnostics(html, pageUrl, extraCandidates = servers)
        if (result.streams.isEmpty()) {
            throw Exception(result.formatDiagnosticError("Yomi"))
        }
        return ExtensionUtils.toAniyomiVideos(result.streams)
    }

    override fun videoListSelector() = throw UnsupportedOperationException()
    override fun videoFromElement(element: Element): Video = throw UnsupportedOperationException()
    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()

    private class SortFilter : AnimeFilter.Select<String>(
        "Sort (when search is empty)",
        arrayOf("Default", "Popular", "Latest"),
    ) {
        fun selectedValue(): String = when (state) {
            1 -> "popular"
            2 -> "latest"
            else -> ""
        }
    }
}
