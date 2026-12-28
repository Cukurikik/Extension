package eu.kanade.tachiyomi.animeextension.en.aniwatch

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

class AniWatch : BaseParsedAnimeSource() {

    companion object {
        const val DEFAULT_BASE_URL = "https://aniwatchtv.ws"
    }

    override val name = "AniWatch"
    override val defaultBaseUrl = DEFAULT_BASE_URL
    override val lang = "en"
    override val supportsLatest = true

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun popularAnimeSelector() = "div.flw-item, div.item"

    override fun fallbackAnimeSelectors() = listOf("a.card-link", "article:has(a[href] img)", "a[href*='/watch/']:has(img)")

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/most-popular?page=$page", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = if (element.tagName() == "a") element else element.selectFirst("a[href]") ?: return SAnime.create()
        val img = element.selectFirst("img")
        val rawTitle = element.selectFirst(".item-name, .film-name, h2, h3")?.text().orEmpty()
            .ifBlank { link.attr("title") }
            .ifBlank { img?.attr("alt").orEmpty() }
            .ifBlank { link.text().trim() }
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = rawTitle.trim()
            thumbnail_url = ExtensionUtils.cleanImageUrl(img, baseUrl)
        }
    }

    override fun popularAnimeNextPageSelector() = "a[title='Next'], li.page-item.active + li a, a[rel=next]"

    override fun latestUpdatesSelector() = popularAnimeSelector()

    override fun latestUpdatesRequest(page: Int): Request =
        GET("$baseUrl/recently-updated?page=$page", headers)

    override fun latestUpdatesFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun latestUpdatesNextPageSelector() = popularAnimeNextPageSelector()

    override fun searchAnimeSelector() = popularAnimeSelector()

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val cleanQuery = query.trim()
        val listPath = filters.filterIsInstance<BrowseFilter>().firstOrNull()?.selectedPath()
        val url = if (cleanQuery.isEmpty() && !listPath.isNullOrBlank()) {
            "$baseUrl/$listPath".toHttpUrl().newBuilder()
                .addQueryParameter("page", page.toString())
                .build()
        } else {
            "$baseUrl/search".toHttpUrl().newBuilder()
                .addQueryParameter("keyword", cleanQuery)
                .addQueryParameter("page", page.toString())
                .build()
        }
        return GET(url, headers)
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(BrowseFilter())

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector() = popularAnimeNextPageSelector()

    override fun animeDetailsParse(document: Document): SAnime {
        val meta = ExtensionUtils.parseOgDetails(document, "a[href*='/genre/']", document.location())
        return ExtensionUtils.applyMeta(SAnime.create(), meta)
    }

    override fun episodeListSelector() = "a[href*='/watch/']"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val pageUrl = response.request.url.toString()
        val doc = response.use { Jsoup.parse(it.body?.string().orEmpty(), pageUrl) }
        val items = doc.select(episodeListSelector()).distinctBy { it.absUrl("href") }
        if (items.isEmpty()) {
            return listOf(
                SEpisode.create().apply {
                    setUrlWithoutDomain(pageUrl)
                    name = "Episode 1"
                    episode_number = 1f
                },
            )
        }
        return items.mapIndexed { idx, el ->
            episodeFromElement(el).apply {
                episode_number = ExtensionUtils.extractEpisodeNumber(name, (idx + 1).toFloat())
            }
        }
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
            throw Exception(result.formatDiagnosticError("AniWatch"))
        }
        return ExtensionUtils.toAniyomiVideos(result.streams)
    }

    override fun videoListSelector() = throw UnsupportedOperationException()
    override fun videoFromElement(element: Element): Video = throw UnsupportedOperationException()
    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()

    private class BrowseFilter : AnimeFilter.Select<String>(
        "Browse (when search is empty)",
        arrayOf("Default", "Most Popular", "Recently Updated"),
    ) {
        fun selectedPath(): String = when (state) {
            1 -> "most-popular"
            2 -> "recently-updated"
            else -> ""
        }
    }
}
