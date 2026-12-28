package eu.kanade.tachiyomi.animeextension.en.aniwatch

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

class AniWatch : ParsedAnimeHttpSource() {

    override val name = "AniWatch"
    override val baseUrl = "https://aniwatchtv.ws"
    override val lang = "en"
    override val supportsLatest = true

    override fun popularAnimeSelector() = "div.flw-item, div.item"

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/home", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = element.selectFirst("a[href]") ?: return SAnime.create()
        val img = element.selectFirst("img")
        val rawTitle = element.selectFirst(".item-name, .film-name, h2, h3")?.text().orEmpty()
            .ifBlank { link.attr("title") }
            .ifBlank { img?.attr("alt").orEmpty() }
            .ifBlank { link.text().trim() }
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = rawTitle.trim()
            thumbnail_url = img?.attr("data-src")?.ifBlank { img.attr("src") }
        }
    }

    override fun popularAnimeNextPageSelector() = "a[title='Next'], li.page-item.active + li a"

    override fun latestUpdatesSelector() = popularAnimeSelector()
    override fun latestUpdatesRequest(page: Int): Request = popularAnimeRequest(page)
    override fun latestUpdatesFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun latestUpdatesNextPageSelector() = popularAnimeNextPageSelector()

    override fun searchAnimeSelector() = popularAnimeSelector()

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return GET("$baseUrl/search?keyword=$q&page=$page", headers)
    }

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector() = popularAnimeNextPageSelector()

    override fun animeDetailsParse(document: Document): SAnime {
        return SAnime.create().apply {
            title = document.selectFirst("meta[property=og:title]")?.attr("content") ?: document.title()
            thumbnail_url = document.selectFirst("meta[property=og:image]")?.attr("content")
            description = document.selectFirst("meta[name=description], meta[property=og:description]")?.attr("content")
        }
    }

    override fun episodeListSelector() = "a[href*='/watch/']"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val pageUrl = response.request.url.toString()
        val doc = response.use { Jsoup.parse(it.body?.string().orEmpty(), pageUrl) }
        val items = doc.select(episodeListSelector())
        if (items.isEmpty()) {
            return listOf(
                SEpisode.create().apply {
                    setUrlWithoutDomain(pageUrl)
                    name = "Episode 1"
                    episode_number = 1f
                }
            )
        }
        return items.mapIndexed { idx, el ->
            episodeFromElement(el).apply {
                if (episode_number <= 0f) episode_number = (idx + 1).toFloat()
            }
        }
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
