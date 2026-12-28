package eu.kanade.tachiyomi.animeextension.id.rebahinlk21

import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.util.asJsoup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.net.URLEncoder

class RebahinLK21 : AnimeHttpSource() {

    override val name = "Rebahin LK21"
    override val baseUrl = "https://rebahinlk21.lol"
    override val lang = "id"
    override val supportsLatest = true

    private val json = Json { ignoreUnknownKeys = true }

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/wp-json/wp/v2/posts?per_page=20&page=$page&_embed=1", headers)

    override fun popularAnimeParse(response: Response): AnimesPage {
        val body = response.body?.string().orEmpty()
        val array = json.parseToJsonElement(body).jsonArray
        val list = array.mapNotNull { elem ->
            val obj = elem.jsonObject
            val link = obj["link"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val rawTitle = obj["title"]?.jsonObject?.get("rendered")?.jsonPrimitive?.content ?: return@mapNotNull null
            val cover = obj["_embedded"]?.jsonObject
                ?.get("wp:featuredmedia")?.jsonArray
                ?.firstOrNull()?.jsonObject
                ?.get("source_url")?.jsonPrimitive?.content
            SAnime.create().apply {
                setUrlWithoutDomain(link)
                title = Jsoup.parse(rawTitle).text()
                thumbnail_url = cover
            }
        }
        return AnimesPage(list, list.size >= 20)
    }

    override fun latestUpdatesRequest(page: Int): Request = popularAnimeRequest(page)
    override fun latestUpdatesParse(response: Response): AnimesPage = popularAnimeParse(response)

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return GET("$baseUrl/wp-json/wp/v2/posts?per_page=20&page=$page&search=$q&_embed=1", headers)
    }

    override fun searchAnimeParse(response: Response): AnimesPage = popularAnimeParse(response)

    override fun animeDetailsParse(response: Response): SAnime {
        val doc = response.asJsoup()
        return SAnime.create().apply {
            title = doc.selectFirst("meta[property=og:title]")?.attr("content") ?: doc.title()
            thumbnail_url = doc.selectFirst("meta[property=og:image]")?.attr("content")
            description = doc.selectFirst("meta[name=description], meta[property=og:description]")?.attr("content")
            genre = doc.select("a[rel='category tag']").map { it.text().trim() }.distinct().joinToString(", ")
        }
    }

    override fun episodeListParse(response: Response): List<SEpisode> {
        val doc = response.asJsoup()
        val url = response.request.url.toString()
        val ep = SEpisode.create().apply {
            setUrlWithoutDomain(url)
            name = doc.selectFirst("meta[property=og:title]")?.attr("content") ?: "Full Movie"
            episode_number = 1f
        }
        return listOf(ep)
    }

    override fun videoListParse(response: Response): List<Video> {
        val doc = response.asJsoup()
        val videos = mutableListOf<Video>()
        doc.select("iframe[src]").forEach { iframe ->
            var src = iframe.attr("src").trim()
            if (src.startsWith("//")) src = "https:$src"
            if (src.isNotEmpty() && !src.contains("facebook") && !src.contains("google") && !src.contains("disqus")) {
                videos.add(Video(src, "Embed Player", src))
            }
        }
        return videos
    }
}
