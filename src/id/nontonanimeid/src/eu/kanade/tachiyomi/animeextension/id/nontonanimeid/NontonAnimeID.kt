package eu.kanade.tachiyomi.animeextension.id.nontonanimeid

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

class NontonAnimeID : ParsedAnimeHttpSource() {

    override val name = "NontonAnimeID"
    override val baseUrl = "https://nontonanime.id"
    override val lang = "id"
    override val supportsLatest = true

    override fun popularAnimeSelector() = "a[href*='/anime/']"

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val img = element.selectFirst("img")
        val rawTitle = element.attr("title")
            .replaceFirst(Regex("^Detail\\s+", RegexOption.IGNORE_CASE), "")
            .ifBlank { element.selectFirst(".trending-anime-title, h2, h3")?.text().orEmpty() }
            .ifBlank { img?.attr("alt").orEmpty() }
            .ifBlank { element.text().trim() }
        return SAnime.create().apply {
            setUrlWithoutDomain(element.absUrl("href"))
            title = rawTitle.trim()
            thumbnail_url = img?.attr("data-src")?.ifBlank { img.attr("src") }
        }
    }

    override fun popularAnimeNextPageSelector(): String? = null

    override fun latestUpdatesSelector() = popularAnimeSelector()
    override fun latestUpdatesRequest(page: Int): Request = popularAnimeRequest(page)
    override fun latestUpdatesFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun latestUpdatesNextPageSelector(): String? = null

    override fun searchAnimeSelector() = popularAnimeSelector()

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return GET("$baseUrl/search?q=$q&page=$page", headers)
    }

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector(): String? = null

    override fun animeDetailsParse(document: Document): SAnime {
        return SAnime.create().apply {
            title = document.selectFirst("meta[property=og:title]")?.attr("content") ?: document.title()
            thumbnail_url = document.selectFirst("meta[property=og:image]")?.attr("content")
            description = document.selectFirst("meta[name=description], meta[property=og:description]")?.attr("content")
            genre = document.select(".anime-genre-tag").map { it.text().trim() }.distinct().joinToString(", ")
        }
    }

    override fun episodeListSelector() = "a[href*='/episode'], a[href*='/watch/']"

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
