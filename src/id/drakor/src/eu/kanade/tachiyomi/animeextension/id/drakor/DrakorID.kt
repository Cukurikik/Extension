package eu.kanade.tachiyomi.animeextension.id.drakor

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

class DrakorID : ParsedAnimeHttpSource() {

    override val name = "Drakor ID"
    override val baseUrl = "https://drakorid.to"
    override val lang = "id"
    override val supportsLatest = true

    override fun popularAnimeSelector() = "article.movie-list-card"

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/page/$page/", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = element.selectFirst("a.movie-list-card__media") ?: element.selectFirst("a[href]")!!
        val img = element.selectFirst("img")
        val rawCover = img?.attr("data-src")?.ifBlank { img.attr("src") }
        val cover = if (rawCover != null && !rawCover.contains("logo") && !rawCover.contains("loader.gif")) rawCover else null
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = element.selectFirst("h2, h3, .movie-list-card__title")?.text()?.trim()
                ?: link.attr("title").ifBlank { img?.attr("alt").orEmpty() }
            thumbnail_url = cover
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
        return GET("$baseUrl/cari.html?q=$q&page=$page", headers)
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
                }
            )
        }
        return buttons.map { btn ->
            val num = btn.attr("data-episode").trim()
            val label = btn.attr("data-ep-label").ifBlank { "Episode $num" }
            SEpisode.create().apply {
                setUrlWithoutDomain("$pageUrl?ep=$num")
                name = label
                episode_number = num.toFloatOrNull() ?: 1f
            }
        }
    }

    override fun episodeFromElement(element: Element): SEpisode = throw UnsupportedOperationException()

    override fun videoListSelector() = "iframe[src]"

    override fun videoFromElement(element: Element): Video {
        var src = element.attr("src").trim()
        if (src.startsWith("//")) src = "https:$src"
        return Video(src, "Embed Player", src)
    }

    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()
}
