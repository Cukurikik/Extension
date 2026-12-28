package eu.kanade.tachiyomi.animeextension.en.nineanime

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

class NineAnime : BaseParsedAnimeSource() {

    companion object {
        const val DEFAULT_BASE_URL = "https://9anime.ke"
    }

    override val name = "9anime"
    override val defaultBaseUrl = DEFAULT_BASE_URL
    override val lang = "en"
    override val supportsLatest = true

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun popularAnimeSelector() = "a.card-link"

    override fun fallbackAnimeSelectors() = listOf("div.flw-item", "article:has(a[href] img)", "a[href*='/watch/']:has(img)")

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/statuses/ongoing/?page=$page", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = if (element.tagName() == "a") element else element.selectFirst("a[href]") ?: return SAnime.create()
        val img = element.selectFirst("img")
        val rawTitle = element.selectFirst(".card-title, .film-name, h2, h3")?.text().orEmpty()
            .ifBlank { img?.attr("alt").orEmpty() }
            .ifBlank { link.attr("title") }
            .ifBlank { link.text().trim() }
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = rawTitle.trim()
            thumbnail_url = ExtensionUtils.cleanImageUrl(img, baseUrl)
        }
    }

    override fun popularAnimeNextPageSelector() = "a.rp-next, a.page-btn:has(span.sr-only:contains(Next)), a[title='Next'], a[rel=next]"

    override fun latestUpdatesSelector() = popularAnimeSelector()

    override fun latestUpdatesRequest(page: Int): Request =
        if (page <= 1) GET("$baseUrl/", headers) else GET("$baseUrl/page/$page", headers)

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
        } else if (cleanQuery.isEmpty()) {
            if (page <= 1) "$baseUrl/".toHttpUrl() else "$baseUrl/page/$page".toHttpUrl()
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
            throw Exception(result.formatDiagnosticError("9anime"))
        }
        return ExtensionUtils.toAniyomiVideos(result.streams)
    }

    override fun videoListSelector() = throw UnsupportedOperationException()
    override fun videoFromElement(element: Element): Video = throw UnsupportedOperationException()
    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()

    private class BrowseFilter : AnimeFilter.Select<String>(
        "Browse (when search is empty)",
        arrayOf("Default", "Ongoing", "Movies", "TV Series", "OVA"),
    ) {
        fun selectedPath(): String = when (state) {
            1 -> "statuses/ongoing/"
            2 -> "types/movie/"
            3 -> "types/tv/"
            4 -> "types/ova/"
            else -> ""
        }
    }
}
