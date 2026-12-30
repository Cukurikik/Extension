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
import org.json.JSONObject
import java.net.URLEncoder

class AnimetsuSiteExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "animetsusite",
        name = "Animetsu (site)",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "Animetsu (animetsu.site) JSON API v2 catalog/search provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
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

    private fun parseList(body: String, key: String): List<MediaSummary> {
        val root = JSONObject(body)
        val arr = root.optJSONArray(key) ?: return emptyList()
        val out = mutableListOf<MediaSummary>()
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val id = it.optString("anilist_id").ifBlank { it.optString("id") }
            if (id.isBlank()) continue
            val titleObj = it.optJSONObject("title")
            val title = if (titleObj != null) {
                titleObj.optString("english")
                    .ifBlank { titleObj.optString("romaji") }
                    .ifBlank { titleObj.optString("native") }
                    .ifBlank { id }
            } else {
                it.optString("title").ifBlank { id }
            }
            val imgObj = it.optJSONObject("cover_image")
            val cover = imgObj?.optString("extraLarge")
                ?.ifBlank { imgObj.optString("large") }
                ?.ifBlank { imgObj.optString("medium") }
                ?.ifBlank { null }
            out.add(
                MediaSummary(
                    sourceId = info.id,
                    id = id,
                    title = title,
                    url = "$BASE_URL/anime/$id",
                    coverUrl = cover,
                ),
            )
        }
        return out
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val req = Request.Builder()
            .url("$API_URL/home")
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Animetsu (site) HTTP ${resp.code}")
            val items = parseList(resp.body?.string().orEmpty(), "trending")
            return PagedResult(items = items, page = page, hasNextPage = false)
        }
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = query.trim()
        if (q.isEmpty()) return PagedResult(items = emptyList(), page = page, hasNextPage = false)
        val enc = URLEncoder.encode(q, "UTF-8")
        val req = Request.Builder()
            .url("$API_URL/search?query=$enc&page=$page")
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Animetsu (site) HTTP ${resp.code}")
            val items = parseList(resp.body?.string().orEmpty(), "results")
            return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
        }
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails = MediaDetails(
        sourceId = info.id,
        id = itemId.ifBlank { url.removePrefix("$BASE_URL/anime/").trim('/') },
        title = "Anime $itemId",
        url = url.ifBlank { "$BASE_URL/anime/$itemId" },
        coverUrl = null,
        description = null,
        status = null,
        genres = emptyList(),
    )

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> = emptyList()

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://animetsu.site"
        const val API_URL = "https://api.animetsu.site/v2/api/anime"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
