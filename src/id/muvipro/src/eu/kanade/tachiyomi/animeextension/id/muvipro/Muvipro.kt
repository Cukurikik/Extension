package eu.kanade.tachiyomi.animeextension.id.muvipro

import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

class Muvipro : ParsedAnimeHttpSource() {

    override val name = "Muvipro Film"
    override val baseUrl = "https://filmlayarkaca21.xyz"
    override val lang = "id"
    override val supportsLatest = true

    // Mirror lain yang terverifikasi:
    // - https://indoxxidlix.global
    // - https://lk21layarkaca21film.live
    // - https://idlix.casa
    // - https://klikxxi.stream

    override fun popularAnimeSelector() = "article.item-infinite[itemtype*=Movie]"

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/page/$page/", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = element.selectFirst("a[itemprop=url]") ?: element.selectFirst("a[href]")!!
        val img = element.selectFirst("img")
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = link.attr("title").ifBlank { element.selectFirst("h2, h3, [itemprop=name]")?.text().orEmpty() }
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
            title = document.selectFirst("h1.entry-title, meta[property=og:title]")?.let {
                if (it.tagName() == "meta") it.attr("content") else it.text()
            }.orEmpty()
            thumbnail_url = document.selectFirst("meta[property=og:image]")?.attr("content")
            description = document.selectFirst("meta[name=description], meta[property=og:description]")?.attr("content")
            genre = document.select("span[itemprop=genre] a, a[rel='category tag']")
                .map { it.text().trim() }.distinct().joinToString(", ")
        }
    }

    override fun episodeListSelector() = "div.gmr-listseries a"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val doc = response.use { org.jsoup.Jsoup.parse(it.body?.string().orEmpty(), it.request.url.toString()) }
        val items = doc.select(episodeListSelector())
        if (items.isEmpty()) {
            val url = response.request.url.toString()
            return listOf(
                SEpisode.create().apply {
                    setUrlWithoutDomain(url)
                    name = "Full Movie"
                    episode_number = 1f
                }
            )
        }
        return items.mapIndexed { idx, el ->
            episodeFromElement(el).apply {
                if (episode_number <= 0f) episode_number = (idx + 1).toFloat()
            }
        }.reversed()
    }

    override fun episodeFromElement(element: Element): SEpisode = SEpisode.create().apply {
        setUrlWithoutDomain(element.absUrl("href"))
        name = element.text().trim().ifBlank { "Episode" }
    }

    override fun videoListSelector() = "iframe[src]"

    override fun videoFromElement(element: Element): Video {
        var src = element.attr("src").trim()
        if (src.startsWith("//")) src = "https:$src"
        return Video(src, "Embed Player", src)
    }

    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()
}
