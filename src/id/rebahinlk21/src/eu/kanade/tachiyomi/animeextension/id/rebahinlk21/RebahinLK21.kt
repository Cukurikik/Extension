package eu.kanade.tachiyomi.animeextension.id.rebahinlk21

import eu.kanade.tachiyomi.animeextension.lib.BaseHttpAnimeSource
import eu.kanade.tachiyomi.animeextension.lib.ExtensionUtils
import eu.kanade.tachiyomi.animeextension.lib.WpPostsParser
import eu.kanade.tachiyomi.animeextension.lib.extractor.StreamExtractorPipeline
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.util.asJsoup
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response

class RebahinLK21 : BaseHttpAnimeSource() {

    companion object {
        const val DEFAULT_BASE_URL = "https://rebahinlk21.lol"
        private const val PER_PAGE = 20
    }

    override val name = "Rebahin LK21"
    override val defaultBaseUrl = DEFAULT_BASE_URL
    override val lang = "id"
    override val supportsLatest = true

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun popularAnimeRequest(page: Int): Request {
        // Distinct from latestUpdates by ordering on recent updates/activity.
        val url = "$baseUrl/wp-json/wp/v2/posts".toHttpUrl().newBuilder()
            .addQueryParameter("per_page", PER_PAGE.toString())
            .addQueryParameter("page", page.toString())
            .addQueryParameter("orderby", "modified")
            .addQueryParameter("order", "desc")
            .addQueryParameter("_embed", "1")
            .build()
        return GET(url, headers)
    }

    override fun popularAnimeParse(response: Response): AnimesPage {
        val pageUrl = response.request.url.toString()
        val body = response.use { it.body?.string().orEmpty() }
        eu.kanade.tachiyomi.animeextension.lib.CloudflareDetector.throwIfChallenge(body, pageUrl, response.code)
        val parsed = WpPostsParser.parsePostsPage(body, perPage = PER_PAGE, filterNonMedia = true)
        val list = parsed.items.map { item ->
            SAnime.create().apply {
                setUrlWithoutDomain(item.link)
                title = item.title
                thumbnail_url = item.thumbnailUrl
                description = item.excerpt
                if (item.genres.isNotEmpty()) {
                    genre = item.genres.joinToString(", ")
                }
            }
        }
        return AnimesPage(list, parsed.hasNextPage)
    }

    override fun latestUpdatesRequest(page: Int): Request {
        val url = "$baseUrl/wp-json/wp/v2/posts".toHttpUrl().newBuilder()
            .addQueryParameter("per_page", PER_PAGE.toString())
            .addQueryParameter("page", page.toString())
            .addQueryParameter("orderby", "date")
            .addQueryParameter("order", "desc")
            .addQueryParameter("_embed", "1")
            .build()
        return GET(url, headers)
    }

    override fun latestUpdatesParse(response: Response): AnimesPage = popularAnimeParse(response)

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val builder = "$baseUrl/wp-json/wp/v2/posts".toHttpUrl().newBuilder()
            .addQueryParameter("per_page", PER_PAGE.toString())
            .addQueryParameter("page", page.toString())
            .addQueryParameter("_embed", "1")

        val cleanQuery = query.trim()
        if (cleanQuery.isNotEmpty()) {
            builder.addQueryParameter("search", cleanQuery)
        }

        val orderBy = filters.filterIsInstance<OrderFilter>().firstOrNull()?.selectedValue() ?: "modified"
        val sortDir = filters.filterIsInstance<SortDirectionFilter>().firstOrNull()?.selectedValue() ?: "desc"
        builder.addQueryParameter("orderby", orderBy)
        builder.addQueryParameter("order", sortDir)

        return GET(builder.build(), headers)
    }

    override fun searchAnimeParse(response: Response): AnimesPage = popularAnimeParse(response)

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(
        OrderFilter(),
        SortDirectionFilter(),
    )

    override fun animeDetailsParse(response: Response): SAnime {
        val pageUrl = response.request.url.toString()
        val doc = response.asJsoup()
        val meta = ExtensionUtils.parseOgDetails(doc, "a[rel='category tag']", pageUrl)
        return ExtensionUtils.applyMeta(SAnime.create(), meta)
    }

    override fun episodeListParse(response: Response): List<SEpisode> {
        val pageUrl = response.request.url.toString()
        val doc = response.asJsoup()
        val episodeLinks = doc.select("a[href*='episode'], .list-episode a[href]")
            .filter { el ->
                val href = el.absUrl("href")
                href.isNotBlank() && href != pageUrl
            }
            .distinctBy { it.absUrl("href") }

        if (episodeLinks.isNotEmpty()) {
            return episodeLinks.mapIndexed { idx, el ->
                val label = el.text().trim().ifBlank { "Episode ${idx + 1}" }
                SEpisode.create().apply {
                    setUrlWithoutDomain(el.absUrl("href"))
                    name = label
                    episode_number = ExtensionUtils.extractEpisodeNumber(label, (idx + 1).toFloat())
                }
            }.sortedByDescending { it.episode_number }
        }

        val movieTitle = ExtensionUtils.parseOgDetails(doc, pageUrl = pageUrl).title
            .ifBlank { "Full Movie" }
        return listOf(
            SEpisode.create().apply {
                setUrlWithoutDomain(pageUrl)
                name = movieTitle
                episode_number = 1f
            },
        )
    }

    override fun videoListParse(response: Response): List<Video> {
        val pageUrl = response.request.url.toString()
        val html = response.use { it.body?.string().orEmpty() }
        val result = extractorPipeline.extractWithDiagnostics(html, pageUrl)
        if (result.streams.isEmpty()) {
            throw Exception(result.formatDiagnosticError("Rebahin LK21"))
        }
        return ExtensionUtils.toAniyomiVideos(result.streams)
    }

    private class OrderFilter : AnimeFilter.Select<String>(
        "Urutkan Berdasarkan",
        arrayOf("Diperbarui (Populer)", "Terbaru", "Judul", "Relevansi"),
    ) {
        fun selectedValue(): String = when (state) {
            1 -> "date"
            2 -> "title"
            3 -> "relevance"
            else -> "modified"
        }
    }

    private class SortDirectionFilter : AnimeFilter.Select<String>(
        "Arah Urutan",
        arrayOf("Terbesar/Terbaru (DESC)", "Terkecil/Terlama (ASC)"),
    ) {
        fun selectedValue(): String = if (state == 1) "asc" else "desc"
    }
}
