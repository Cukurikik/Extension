package com.hutatsu.extension.anime.animetsusite

import com.hutatsu.extension.api.model.EpisodeItem
import com.hutatsu.extension.api.model.ExtensionCapability
import com.hutatsu.extension.api.model.ExtensionCategory
import com.hutatsu.extension.api.model.ExtensionInfo
import com.hutatsu.extension.api.model.MediaDetails
import com.hutatsu.extension.api.model.MediaSummary
import com.hutatsu.extension.api.model.PagedResult
import com.hutatsu.extension.api.model.SourceEntry
import com.hutatsu.extension.api.model.VideoSourceItem
import com.hutatsu.extension.api.service.HutatsuExtensionService
import com.hutatsu.extension.api.source.AnimeSource
import com.hutatsu.extension.api.source.BaseSource
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

class AnimetsuSiteExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "animetsusite",
        name = "Animetsu (site)",
        packageName = packageName,
        versionName = "1.1.0",
        versionCode = 2L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "Animetsu (animetsu.site) JSON API v2 catalog/search/details/episodes provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(AnimetsuSiteSource(client))
}

private class AnimetsuSiteSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "animetsusite",
        name = "Animetsu (site)",
        baseUrl = BASE_URL,
        language = "en",
        category = ExtensionCategory.ANIME,
    )

    private fun fetchBody(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Animetsu (site) HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseTitle(it: JSONObject, fallback: String): String {
        val titleObj = it.optJSONObject("title")
        return if (titleObj != null) {
            titleObj.optString("english")
                .ifBlank { titleObj.optString("romaji") }
                .ifBlank { titleObj.optString("native") }
                .ifBlank { fallback }
        } else {
            it.optString("title").ifBlank { fallback }
        }
    }

    private fun parseCover(it: JSONObject): String? {
        val imgObj = it.optJSONObject("cover_image") ?: return null
        return imgObj.optString("extraLarge")
            .ifBlank { imgObj.optString("large") }
            .ifBlank { imgObj.optString("medium") }
            .ifBlank { null }
    }

    private fun parseList(body: String, key: String): List<MediaSummary> {
        val root = JSONObject(body)
        val arr = root.optJSONArray(key) ?: return emptyList()
        val out = mutableListOf<MediaSummary>()
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val id = it.optString("anilist_id").ifBlank { it.optString("id") }
            if (id.isBlank()) continue
            out.add(
                MediaSummary(
                    sourceId = info.id,
                    id = id,
                    title = parseTitle(it, id),
                    url = "$BASE_URL/anime/$id",
                    coverUrl = parseCover(it),
                ),
            )
        }
        return out
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val items = parseList(fetchBody("$API_URL/home"), "trending")
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = query.trim()
        if (q.isEmpty()) return PagedResult(items = emptyList(), page = page, hasNextPage = false)
        val enc = URLEncoder.encode(q, "UTF-8")
        val items = parseList(fetchBody("$API_URL/search?query=$enc&page=$page"), "results")
        return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val id = itemId.ifBlank { url.removePrefix("$BASE_URL/anime/").trim('/') }
        val infoObj = JSONObject(fetchBody("$API_URL/info/${URLEncoder.encode(id, "UTF-8")}"))
        val genresArr = infoObj.optJSONArray("genres")
        val genres = mutableListOf<String>()
        if (genresArr != null) {
            for (i in 0 until genresArr.length()) {
                val g = genresArr.optString(i)
                if (g.isNotBlank()) genres.add(g)
            }
        }
        val desc = infoObj.optString("description")
            .ifBlank { infoObj.optString("synopsis") }
            .ifBlank { null }
        return MediaDetails(
            sourceId = info.id,
            id = id,
            title = parseTitle(infoObj, id),
            url = "$BASE_URL/anime/$id",
            coverUrl = parseCover(infoObj),
            description = desc,
            status = infoObj.optString("status").ifBlank { null },
            genres = genres,
        )
    }

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> {
        val id = itemId.ifBlank { url.removePrefix("$BASE_URL/anime/").trim('/') }
        val body = fetchBody("$API_URL/eps/${URLEncoder.encode(id, "UTF-8")}")
        val arr = JSONArray(body)
        val out = mutableListOf<EpisodeItem>()
        for (i in 0 until arr.length()) {
            val ep = arr.optJSONObject(i) ?: continue
            val epId = ep.optString("id").ifBlank { "$id-ep-${i + 1}" }
            val num = ep.optDouble("ep_num", ep.optDouble("number", (i + 1).toDouble()))
            val title = ep.optString("title")
                .ifBlank { ep.optString("name") }
                .ifBlank { "Episode ${num.toInt()}" }
            out.add(
                EpisodeItem(
                    id = epId,
                    title = title,
                    url = "$BASE_URL/watch/$id/${num.toInt()}",
                    number = if (num.isNaN()) null else num,
                ),
            )
        }
        return out.sortedBy { it.number ?: Double.MAX_VALUE }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://animetsu.site"
        const val API_URL = "https://api.animetsu.site/v2/api/anime"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
