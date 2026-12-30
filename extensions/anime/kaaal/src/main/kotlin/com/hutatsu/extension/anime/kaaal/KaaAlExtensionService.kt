package com.hutatsu.extension.anime.kaaal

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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder

class KaaAlExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "kaaal",
        name = "KickAssAnime (al)",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "KickAssAnime (kaa.al) JSON API catalog/details/episodes provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(KaaAlSource(client))
}

private class KaaAlSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "kaaal",
        name = "KickAssAnime (al)",
        baseUrl = BASE_URL,
        language = "en",
        category = ExtensionCategory.ANIME,
    )

    private fun parseSearchJson(body: String): List<MediaSummary> {
        val root = JSONObject(body)
        val arr = root.optJSONArray("result") ?: return emptyList()
        val out = mutableListOf<MediaSummary>()
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val slug = it.optString("slug")
            if (slug.isBlank()) continue
            val title = it.optString("title")
                .ifBlank { it.optString("title_en") }
                .ifBlank { slug.replace('-', ' ') }
            val posterHq = it.optJSONObject("poster")?.optString("hq")?.ifBlank { null }
            val cover = posterHq?.let { "$BASE_URL/image/poster/$it.webp" }
            out.add(
                MediaSummary(
                    sourceId = info.id,
                    id = slug,
                    title = title,
                    url = "$BASE_URL/$slug",
                    coverUrl = cover,
                ),
            )
        }
        return out
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val req = Request.Builder()
            .url("$BASE_URL/api/show/recent?type=sub&page=$page")
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("KickAssAnime (al) HTTP ${resp.code}")
            val items = parseSearchJson(resp.body?.string().orEmpty())
            return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
        }
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = query.trim()
        if (q.isEmpty()) return PagedResult(items = emptyList(), page = page, hasNextPage = false)
        val payload = JSONObject().put("query", q).put("page", page).toString()
        val req = Request.Builder()
            .url("$BASE_URL/api/fsearch")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("KickAssAnime (al) HTTP ${resp.code}")
            val items = parseSearchJson(resp.body?.string().orEmpty())
            return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
        }
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val slug = itemId.ifBlank { url.removePrefix(BASE_URL).trim('/') }
        val req = Request.Builder()
            .url("$BASE_URL/api/show/${URLEncoder.encode(slug, "UTF-8")}")
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("KickAssAnime (al) HTTP ${resp.code}")
            val show = JSONObject(resp.body?.string().orEmpty())
            val title = show.optString("title").ifBlank { show.optString("title_en") }.ifBlank { slug }
            val posterHq = show.optJSONObject("poster")?.optString("hq")?.ifBlank { null }
            val genresArr = show.optJSONArray("genres")
            val genres = mutableListOf<String>()
            if (genresArr != null) {
                for (i in 0 until genresArr.length()) {
                    genresArr.optString(i)?.takeIf { it.isNotBlank() }?.let { genres.add(it) }
                }
            }
            return MediaDetails(
                sourceId = info.id,
                id = slug,
                title = title,
                url = "$BASE_URL/$slug",
                coverUrl = posterHq?.let { "$BASE_URL/image/poster/$it.webp" },
                description = show.optString("synopsis").ifBlank { null },
                status = show.optString("status").ifBlank { null },
                genres = genres,
            )
        }
    }

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> {
        val slug = itemId.ifBlank { url.removePrefix(BASE_URL).trim('/') }
        val req = Request.Builder()
            .url("$BASE_URL/api/show/${URLEncoder.encode(slug, "UTF-8")}/episodes?ep=1&lang=ja-JP")
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$BASE_URL/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val data = JSONObject(resp.body?.string().orEmpty())
            val pages = data.optJSONArray("pages") ?: return emptyList()
            val out = mutableListOf<EpisodeItem>()
            for (i in 0 until pages.length()) {
                val eps = pages.optJSONObject(i)?.optJSONArray("eps") ?: continue
                for (j in 0 until eps.length()) {
                    val num = eps.optDouble(j)
                    if (num.isNaN()) continue
                    out.add(
                        EpisodeItem(
                            id = "$slug-ep-${num.toInt()}",
                            title = "Episode ${num.toInt()}",
                            url = "$BASE_URL/$slug/ep-${num.toInt()}",
                            number = num,
                        ),
                    )
                }
            }
            return out.sortedBy { it.number ?: Double.MAX_VALUE }
        }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://kaa.al"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
