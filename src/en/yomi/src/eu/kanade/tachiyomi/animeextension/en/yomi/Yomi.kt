package eu.kanade.tachiyomi.animeextension.en.yomi

import eu.kanade.tachiyomi.animeextension.lib.BaseHttpAnimeSource
import eu.kanade.tachiyomi.animeextension.lib.CloudflareDetector
import eu.kanade.tachiyomi.animeextension.lib.ExtensionUtils
import eu.kanade.tachiyomi.animeextension.lib.extractor.PlayerTabResolver
import eu.kanade.tachiyomi.animeextension.lib.extractor.StreamExtractorPipeline
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response

/**
 * Yomi frontend (/browse) renders client-side via Next.js using https://api.tenrai.org/v1.
 * Catalog, details, and episodes use Tenrai's Jikan-compatible JSON API directly while
 * watch/video resolution hits https://yomi.to/watch/<mal_id>/<episode>.
 */
class Yomi : BaseHttpAnimeSource() {

    companion object {
        const val DEFAULT_BASE_URL = "https://yomi.to"
        private const val API_BASE = "https://api.tenrai.org/v1"
        private const val PER_PAGE = 20
        private val json = Json { ignoreUnknownKeys = true }
    }

    override val name = "Yomi"
    override val defaultBaseUrl = DEFAULT_BASE_URL
    override val lang = "en"
    override val supportsLatest = true

    private val apiHeaders by lazy {
        headers.newBuilder()
            .set("Referer", "$baseUrl/")
            .set("Origin", baseUrl)
            .set("Accept", "application/json")
            .build()
    }

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun popularAnimeRequest(page: Int): Request =
        GET("$API_BASE/top/anime?page=$page&limit=$PER_PAGE", apiHeaders)

    override fun popularAnimeParse(response: Response): AnimesPage {
        val url = response.request.url.toString()
        val body = response.use { it.body?.string().orEmpty() }
        CloudflareDetector.throwIfChallenge(body, url, response.code)
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return AnimesPage(emptyList(), false)
        val hasNext = (root["pagination"] as? JsonObject)
            ?.get("has_next_page")?.jsonPrimitive?.booleanOrNull ?: false
        val data = root["data"] as? JsonArray ?: return AnimesPage(emptyList(), false)
        val items = data.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            parseAnimeSummary(obj)
        }
        return AnimesPage(items, hasNext)
    }

    override fun latestUpdatesRequest(page: Int): Request =
        GET("$API_BASE/seasons/now?page=$page&limit=$PER_PAGE", apiHeaders)

    override fun latestUpdatesParse(response: Response): AnimesPage = popularAnimeParse(response)

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val cleanQuery = query.trim()
        val listMode = filters.filterIsInstance<BrowseFilter>().firstOrNull()?.selectedMode().orEmpty()
        val url = when {
            cleanQuery.isNotEmpty() -> "$API_BASE/anime".toHttpUrl().newBuilder()
                .addQueryParameter("q", cleanQuery)
                .addQueryParameter("page", page.toString())
                .addQueryParameter("limit", PER_PAGE.toString())
                .build()
            listMode == "now" -> "$API_BASE/seasons/now?page=$page&limit=$PER_PAGE".toHttpUrl()
            listMode == "upcoming" -> "$API_BASE/seasons/upcoming?page=$page&limit=$PER_PAGE".toHttpUrl()
            else -> "$API_BASE/top/anime?page=$page&limit=$PER_PAGE".toHttpUrl()
        }
        return GET(url, apiHeaders)
    }

    override fun searchAnimeParse(response: Response): AnimesPage = popularAnimeParse(response)

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(BrowseFilter())

    override fun animeDetailsRequest(anime: SAnime): Request {
        val malId = extractMalId(anime.url)
        return GET("$API_BASE/anime/$malId", apiHeaders)
    }

    override fun animeDetailsParse(response: Response): SAnime {
        val body = response.use { it.body?.string().orEmpty() }
        val data = runCatching { json.parseToJsonElement(body).jsonObject["data"]?.jsonObject }.getOrNull()
            ?: return SAnime.create()
        return parseAnimeSummary(data) ?: SAnime.create()
    }

    override fun episodeListRequest(anime: SAnime): Request = animeDetailsRequest(anime)

    override fun episodeListParse(response: Response): List<SEpisode> {
        val body = response.use { it.body?.string().orEmpty() }
        val data = runCatching { json.parseToJsonElement(body).jsonObject["data"]?.jsonObject }.getOrNull()
            ?: return emptyList()
        val malId = data["mal_id"]?.jsonPrimitive?.intOrNull ?: return emptyList()
        val total = data["episodes"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 2000) ?: 1
        return (total downTo 1).map { ep ->
            SEpisode.create().apply {
                url = "/watch/$malId/$ep"
                name = "Episode $ep"
                episode_number = ep.toFloat()
            }
        }
    }

    override fun videoListParse(response: Response): List<Video> {
        val pageUrl = response.request.url.toString()
        val html = response.use { it.body?.string().orEmpty() }
        val servers = PlayerTabResolver.extractServerCandidates(html, pageUrl)
        val result = extractorPipeline.extractWithDiagnostics(html, pageUrl, extraCandidates = servers)
        if (result.streams.isEmpty()) {
            throw Exception(result.formatDiagnosticError("Yomi"))
        }
        return ExtensionUtils.toAniyomiVideos(result.streams)
    }

    private fun parseAnimeSummary(obj: JsonObject): SAnime? {
        val malId = obj["mal_id"]?.jsonPrimitive?.intOrNull ?: return null
        val titleText = obj["title_english"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        val images = obj["images"] as? JsonObject
        val jpg = images?.get("jpg") as? JsonObject
        val webp = images?.get("webp") as? JsonObject
        val cover = jpg?.get("large_image_url")?.jsonPrimitive?.contentOrNull
            ?: webp?.get("large_image_url")?.jsonPrimitive?.contentOrNull
            ?: jpg?.get("image_url")?.jsonPrimitive?.contentOrNull
        val synopsis = obj["synopsis"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
        val genres = (obj["genres"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
            ?.joinToString(", ")
            ?.ifBlank { null }
        val statusText = obj["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val statusCode = when {
            statusText.contains("Currently Airing", ignoreCase = true) -> SAnime.ONGOING
            statusText.contains("Finished Airing", ignoreCase = true) -> SAnime.COMPLETED
            else -> SAnime.UNKNOWN
        }
        return SAnime.create().apply {
            url = "/watch/$malId/1"
            title = titleText
            thumbnail_url = cover
            description = synopsis
            genre = genres
            status = statusCode
        }
    }

    private fun extractMalId(rawUrl: String): String {
        val match = Regex("""/(\d+)(?:/\d+)?$""").find(rawUrl.substringBefore("?"))
        return match?.groupValues?.getOrNull(1) ?: rawUrl.filter { it.isDigit() }
    }

    private class BrowseFilter : AnimeFilter.Select<String>(
        "Browse (when search is empty)",
        arrayOf("Top Popular", "Airing Now", "Upcoming"),
    ) {
        fun selectedMode(): String = when (state) {
            1 -> "now"
            2 -> "upcoming"
            else -> "top"
        }
    }
}
