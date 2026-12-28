package eu.kanade.tachiyomi.animeextension.id.drakor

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

class DrakorID : BaseParsedAnimeSource() {

    companion object {
        const val DEFAULT_BASE_URL = "https://drakorid.to"
    }

    override val name = "Drakor ID"
    override val defaultBaseUrl = DEFAULT_BASE_URL
    override val lang = "id"
    override val supportsLatest = true

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun popularAnimeSelector() = "article.trending-card, article.movie-list-card"

    override fun fallbackAnimeSelectors() = listOf("article:has(a[href] img)", ".trending-card", ".movie-list-card")

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/trending.html", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = element.selectFirst("a.trending-card__media, a.movie-list-card__media, a[href]") ?: return SAnime.create()
        val img = element.selectFirst("img")
        val rawTitle = element.selectFirst("h2, h3, .trending-card__title, .movie-list-card__title")?.text()?.trim()
            .orEmpty()
            .ifBlank { link.attr("title") }
            .ifBlank { img?.attr("alt").orEmpty() }
            .ifBlank { link.text().trim() }
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = rawTitle.trim()
            thumbnail_url = ExtensionUtils.cleanImageUrl(img, baseUrl)
        }
    }

    override fun popularAnimeNextPageSelector(): String? = null

    override fun latestUpdatesSelector() = "article.movie-list-card"

    override fun latestUpdatesRequest(page: Int): Request =
        GET("$baseUrl/list/$page", headers)

    override fun latestUpdatesFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun latestUpdatesNextPageSelector() = "a.page-link:contains(Next), a[rel=next], a.next.page-numbers"

    override fun searchAnimeSelector() = "article.movie-list-card, article.trending-card"

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val sort = filters.filterIsInstance<SortFilter>().firstOrNull()?.selectedValue()
        val cleanQuery = query.trim()
        val url = if (cleanQuery.isEmpty() && sort == "popular") {
            "$baseUrl/trending.html".toHttpUrl().newBuilder().build()
        } else if (cleanQuery.isEmpty()) {
            "$baseUrl/list/$page".toHttpUrl().newBuilder().build()
        } else {
            "$baseUrl/cari.html".toHttpUrl().newBuilder()
                .addQueryParameter("q", cleanQuery)
                .addQueryParameter("page", page.toString())
                .apply { if (!sort.isNullOrBlank()) addQueryParameter("sort", sort) }
                .build()
        }
        return GET(url, headers)
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(SortFilter())

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector() = "a.page-link:contains(Next), a[rel=next], a.next.page-numbers"

    override fun animeDetailsParse(document: Document): SAnime {
        val meta = ExtensionUtils.parseOgDetails(document, "a[rel='category tag'], .genre a", document.location())
        return ExtensionUtils.applyMeta(SAnime.create(), meta)
    }

    override fun episodeListSelector() = "button.episode-pick-item[data-episode]"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val pageUrl = response.request.url.toString().substringBefore("?").substringBefore("#")
        val doc = response.use { Jsoup.parse(it.body?.string().orEmpty(), pageUrl) }
        val buttons = doc.select(episodeListSelector())
        if (buttons.isEmpty()) {
            val links = doc.select("a[href*='?ep='], a[href*='/episode']").distinctBy { it.absUrl("href") }
            if (links.isNotEmpty()) {
                return links.mapIndexed { idx, el ->
                    val label = el.text().trim().ifBlank { "Episode ${idx + 1}" }
                    SEpisode.create().apply {
                        setUrlWithoutDomain(el.absUrl("href"))
                        name = label
                        episode_number = ExtensionUtils.extractEpisodeNumber(label, (idx + 1).toFloat())
                    }
                }
            }
            return listOf(
                SEpisode.create().apply {
                    setUrlWithoutDomain(pageUrl)
                    name = "Episode 1"
                    episode_number = 1f
                },
            )
        }
        return buttons.mapIndexed { idx, btn ->
            val num = btn.attr("data-episode").trim()
            val label = btn.attr("data-ep-label").ifBlank { "Episode $num" }
            SEpisode.create().apply {
                setUrlWithoutDomain("$pageUrl?ep=$num")
                name = label
                episode_number = num.toFloatOrNull() ?: (idx + 1).toFloat()
            }
        }
    }

    override fun episodeFromElement(element: Element): SEpisode = throw UnsupportedOperationException()

    override fun videoListParse(response: Response): List<Video> {
        val pageUrl = response.request.url.toString()
        val html = response.use { it.body?.string().orEmpty() }
        val servers = PlayerTabResolver.extractServerCandidates(html, pageUrl)
        val result = extractorPipeline.extractWithDiagnostics(html, pageUrl, extraCandidates = servers)
        if (result.streams.isEmpty()) {
            throw Exception(result.formatDiagnosticError("Drakor ID"))
        }
        return ExtensionUtils.toAniyomiVideos(result.streams)
    }

    override fun videoListSelector() = throw UnsupportedOperationException()
    override fun videoFromElement(element: Element): Video = throw UnsupportedOperationException()
    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()

    private class SortFilter : AnimeFilter.Select<String>(
        "Urutkan",
        arrayOf("Default", "Populer", "Terbaru"),
    ) {
        fun selectedValue(): String = when (state) {
            1 -> "popular"
            2 -> "latest"
            else -> ""
        }
    }
}
