package eu.kanade.tachiyomi.animeextension.id.kebioskop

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

class Kebioskop : BaseParsedAnimeSource() {

    override val name = "BioskopKeren"
    override val baseUrl = "https://bioskopkeren.top"
    override val lang = "id"
    override val supportsLatest = true

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun popularAnimeSelector() = "article.bk-kartu"

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/page/$page/?orderby=popular", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = element.selectFirst("a.bk-kartu-tautan, a[href]") ?: return SAnime.create()
        val img = element.selectFirst("img")
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = link.attr("title").ifBlank { img?.attr("alt").orEmpty() }.ifBlank { link.text().trim() }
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
        val url = "$baseUrl/page/$page/".toHttpUrl().newBuilder()
            .addQueryParameter("s", query.trim())
            .build()
        return GET(url, headers)
    }

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector() = popularAnimeNextPageSelector()

    override fun animeDetailsParse(document: Document): SAnime {
        val meta = ExtensionUtils.parseOgDetails(document, "a[rel='category tag']", document.location())
        return ExtensionUtils.applyMeta(SAnime.create(), meta)
    }

    override fun episodeListSelector() = "a[href*='/episode-']"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val pageUrl = response.request.url.toString()
        val doc = response.use { Jsoup.parse(it.body?.string().orEmpty(), pageUrl) }
        val items = doc.select(episodeListSelector()).distinctBy { it.absUrl("href") }
        if (items.isEmpty()) {
            return listOf(
                SEpisode.create().apply {
                    setUrlWithoutDomain(pageUrl)
                    name = "Full Movie"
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
        val streams = extractorPipeline.extractFromHtml(html, pageUrl)
        if (streams.isEmpty()) {
            throw Exception("Stream video tidak ditemukan di BioskopKeren.")
        }
        return ExtensionUtils.toAniyomiVideos(streams)
    }

    override fun videoListSelector() = throw UnsupportedOperationException()
    override fun videoFromElement(element: Element): Video = throw UnsupportedOperationException()
    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()
}
