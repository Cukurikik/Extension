package com.hutatsu.extension.anime.anichanto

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
import org.jsoup.Jsoup
import java.net.URLEncoder

class AniChanToExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "anichanto",
        name = "AniChan (to)",
        packageName = packageName,
        versionName = "1.1.0",
        versionCode = 2L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "AniChan (anichan.to) Next.js catalog/search JSON API & SSR details provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(AniChanToSource(client))
}

private class AniChanToSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "anichanto",
        name = "AniChan (to)",
        baseUrl = BASE_URL,
        language = "en",
        category = ExtensionCategory.ANIME,
    )

    private fun parseSearchJson(body: String): List<MediaSummary> {
        val root = JSONObject(body)
        val arr = root.optJSONArray("results") ?: return emptyList()
        val out = mutableListOf<MediaSummary>()
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val id = it.optString("id")
            if (id.isBlank()) continue
            val title = it.optString("title")
                .ifBlank { it.optString("titleRomaji") }
                .ifBlank { it.optString("titleNative") }
                .ifBlank { id }
            val cover = it.optString("poster").ifBlank { null }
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

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> =
        search("one piece", page, emptyMap())

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = query.trim()
        if (q.isEmpty()) return PagedResult(items = emptyList(), page = page, hasNextPage = false)
        val enc = URLEncoder.encode(q, "UTF-8")
        val req = Request.Builder()
            .url("$BASE_URL/api/search?q=$enc")
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("AniChan (to) HTTP ${resp.code}")
            val items = parseSearchJson(resp.body?.string().orEmpty())
            return PagedResult(items = items, page = page, hasNextPage = false)
        }
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val id = itemId.ifBlank { url.removePrefix("$BASE_URL/anime/").trim('/') }
        val fullUrl = url.ifBlank { "$BASE_URL/anime/$id" }
        val req = Request.Builder()
            .url(fullUrl)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("AniChan (to) HTTP ${resp.code}")
            val doc = Jsoup.parse(resp.body?.string().orEmpty(), BASE_URL)
            val title = doc.selectFirst("h1")?.text()?.trim().orEmpty().ifBlank { "Anime $id" }
            val cover = doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
            val desc = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.ifBlank { null }
            return MediaDetails(
                sourceId = info.id,
                id = id,
                title = title,
                url = fullUrl,
                coverUrl = cover,
                description = desc,
                status = null,
                genres = emptyList(),
            )
        }
    }

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> = emptyList()

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://anichan.to"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
