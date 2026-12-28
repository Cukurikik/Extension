package eu.kanade.tachiyomi.animeextension.id.kebioskop

import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

class Kebioskop : ParsedAnimeHttpSource() {

    override val name = "BioskopKeren"
    override val baseUrl = "https://bioskopkeren.top"
    override val lang = "id"
    override val supportsLatest = true

    override fun popularAnimeSelector() = "article.bk-kartu"

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/page/$page/", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = element.selectFirst("a.bk-kartu-tautan") ?: element.selectFirst("a[href]")!!
        val img = element.selectFirst("img")
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = link.attr("title").ifBlank { link.text().trim() }
            thumbnail_url = img?.attr("data-src")?.ifBlank { img.attr("src") }
        }
    }

    override fun popularAnimeNextPageSelector() = "a.next.page-numbers, link[rel=next]"

    override fun latestUpdatesSelector() = popularAnimeSelector()
    override fun latestUpdatesRequest(page: Int): Request = popularAnimeRequest(page)
    override fun latestUpdatesFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun latestUpdatesNextPageSelector() = popularAnimeNextPageSelector()

    override fun searchAnimeSelector() = popularAnimeSelector()

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return GET("$baseUrl/page/$page/?s=$q", headers)
    }

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector() = popularAnimeNextPageSelector()

    override fun animeDetailsParse(document: Document): SAnime {
        return SAnime.create().apply {
            title = document.selectFirst("meta[property=og:title]")?.attr("content") ?: document.title()
            thumbnail_url = document.selectFirst("meta[property=og:image]")?.attr("content")
            description = document.selectFirst("meta[name=description], meta[property=og:description]")?.attr("content")
            genre = document.select("a[rel='category tag']").map { it.text().trim() }.distinct().joinToString(", ")
        }
    }

    override fun episodeListSelector() = "a[href*='/episode-']"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val doc = response.use { Jsoup.parse(it.body?.string().orEmpty(), it.request.url.toString()) }
        val items = doc.select(episodeListSelector())
        if (items.isEmpty()) {
            return listOf(
                SEpisode.create().apply {
                    setUrlWithoutDomain(response.request.url.toString())
                    name = "Full Movie"
                    episode_number = 1f
                }
            )
        }
        return items.mapIndexed { idx, el ->
            episodeFromElement(el).apply { episode_number = (idx + 1).toFloat() }
        }
    }

    override fun episodeFromElement(element: Element): SEpisode = SEpisode.create().apply {
        setUrlWithoutDomain(element.absUrl("href"))
        name = element.text().trim().ifBlank { "Episode" }
    }

    override fun videoListSelector() = "[data-embed], iframe[src]"

    override fun videoFromElement(element: Element): Video {
        var src = element.attr("data-embed").ifBlank { element.attr("src") }.trim()
        if (src.startsWith("//")) src = "https:$src"
        return Video(src, "Embed Player", src)
    }

    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()
}
