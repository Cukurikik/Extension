package eu.kanade.tachiyomi.animeextension.id.nontonanimeid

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

class NontonAnimeID : BaseParsedAnimeSource() {

    companion object {
        const val DEFAULT_BASE_URL = "https://nontonanime.id"
    }

    override val name = "NontonAnimeID"
    override val defaultBaseUrl = DEFAULT_BASE_URL
    override val lang = "id"
    override val supportsLatest = true

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun popularAnimeSelector() = "a.trending-styled-card-wrapper[href*='/anime/'], a.anime-card[href*='/anime/']"

    override fun fallbackAnimeSelectors() = listOf("a[href^='/anime/']:has(img[src])", "a[href*='nontonanime.id/anime/']:has(img[src])")

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/trending", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = if (element.tagName() == "a") element else element.selectFirst("a[href]") ?: return SAnime.create()
        val href = link.attr("href")
        if (href.contains("\${")) return SAnime.create()
        val img = element.selectFirst("img[src]")
        val rawTitle = img?.attr("alt").orEmpty()
            .ifBlank { link.attr("title").replaceFirst(Regex("^Detail\\s+", RegexOption.IGNORE_CASE), "") }
            .ifBlank { element.selectFirst(".trending-anime-title, .anime-title, h2, h3")?.text().orEmpty() }
            .ifBlank { link.text().trim() }
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = rawTitle.trim()
            thumbnail_url = ExtensionUtils.cleanImageUrl(img, baseUrl)
        }
    }

    override fun popularAnimeNextPageSelector(): String? = null

    override fun latestUpdatesSelector() = "a.anime-card[href*='/anime/']"

    override fun latestUpdatesRequest(page: Int): Request =
        GET("$baseUrl/", headers)

    override fun latestUpdatesFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun latestUpdatesNextPageSelector(): String? = null

    override fun searchAnimeSelector() = "a.anime-card[href*='/anime/'], a.trending-styled-card-wrapper[href*='/anime/']"

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val cleanQuery = query.trim()
        val order = filters.filterIsInstance<OrderFilter>().firstOrNull()?.selectedValue()
        val url = if (cleanQuery.isEmpty() && order == "popular") {
            "$baseUrl/trending".toHttpUrl().newBuilder().build()
        } else if (cleanQuery.isEmpty() && order == "update") {
            "$baseUrl/".toHttpUrl().newBuilder().build()
        } else {
            "$baseUrl/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", cleanQuery)
                .apply { if (page > 1) addQueryParameter("page", page.toString()) }
                .build()
        }
        return GET(url, headers)
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(OrderFilter())

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector() = "a[rel=next], a.next.page-numbers, li.page-item.active + li a"

    override fun animeDetailsParse(document: Document): SAnime {
        val meta = ExtensionUtils.parseOgDetails(document, ".anime-genre-tag, a[href*='genre']", document.location())
        return ExtensionUtils.applyMeta(SAnime.create(), meta)
    }

    override fun episodeListSelector() = "a[href*='/episode'], a[href*='/watch/']"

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
            throw Exception(result.formatDiagnosticError("NontonAnimeID"))
        }
        return ExtensionUtils.toAniyomiVideos(result.streams)
    }

    override fun videoListSelector() = throw UnsupportedOperationException()
    override fun videoFromElement(element: Element): Video = throw UnsupportedOperationException()
    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()

    private class OrderFilter : AnimeFilter.Select<String>(
        "Urutkan (saat kolom cari kosong)",
        arrayOf("Default", "Populer", "Update Terbaru"),
    ) {
        fun selectedValue(): String = when (state) {
            1 -> "popular"
            2 -> "update"
            else -> ""
        }
    }
}
