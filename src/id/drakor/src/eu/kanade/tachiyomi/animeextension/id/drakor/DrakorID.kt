package eu.kanade.tachiyomi.animeextension.id.drakor

import eu.kanade.tachiyomi.animeextension.lib.BaseParsedAnimeSource
import eu.kanade.tachiyomi.animeextension.lib.ExtensionUtils
import eu.kanade.tachiyomi.animeextension.lib.extractor.StreamExtractorPipeline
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

    override val name = "Drakor ID"
    override val baseUrl = "https://drakorid.to"
    override val lang = "id"
    override val supportsLatest = true

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun popularAnimeSelector() = "article.movie-list-card"

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/page/$page/?sort=popular", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = element.selectFirst("a.movie-list-card__media, a[href]") ?: return SAnime.create()
        val img = element.selectFirst("img")
        val rawTitle = element.selectFirst("h2, h3, .movie-list-card__title")?.text()?.trim()
            .orEmpty()
            .ifBlank { link.attr("title") }
            .ifBlank { img?.attr("alt").orEmpty() }
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = rawTitle.trim()
            thumbnail_url = ExtensionUtils.cleanImageUrl(img, baseUrl)
        }
    }

    override fun popularAnimeNextPageSelector() = "a.next.page-numbers, link[rel=next]"

    override fun latestUpdatesSelector() = popularAnimeSelector()

    override fun latestUpdatesRequest(page: Int): Request =
        GET("$baseUrl/page/$page/", headers)

    override fun latestUpdatesFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun latestUpdatesNextPageSelector() = popularAnimeNextPageSelector()

    override fun searchAnimeSelector() = popularAnimeSelector()

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val url = "$baseUrl/cari.html".toHttpUrl().newBuilder()
            .addQueryParameter("q", query.trim())
            .addQueryParameter("page", page.toString())
            .build()
        return GET(url, headers)
    }

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector() = popularAnimeNextPageSelector()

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
        val streams = extractorPipeline.extractFromHtml(html, pageUrl)
        if (streams.isEmpty()) {
            throw Exception("Stream video tidak ditemukan di Drakor ID.")
        }
        return ExtensionUtils.toAniyomiVideos(streams)
    }

    override fun videoListSelector() = throw UnsupportedOperationException()
    override fun videoFromElement(element: Element): Video = throw UnsupportedOperationException()
    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()
}
