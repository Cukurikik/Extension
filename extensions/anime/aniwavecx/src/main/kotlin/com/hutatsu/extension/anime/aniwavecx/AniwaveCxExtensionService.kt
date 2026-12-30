package com.hutatsu.extension.anime.aniwavecx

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

class AniwaveCxExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "aniwavecx",
        name = "Aniwave (cx)",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "en",
        description = "Aniwave (aniwave.cx) Next.js dynamic /api/search JSON & SSR watch catalog/details/episodes provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(AniwaveCxSource(client))
}

private class AniwaveCxSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "aniwavecx",
        name = "Aniwave (cx)",
        baseUrl = BASE_URL,
        language = "en",
        category = ExtensionCategory.ANIME,
    )

    private fun fetchText(url: String, referer: String = "$BASE_URL/"): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", referer)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Aniwave (cx) HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun slugify(s: String): String =
        s.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifBlank { "anime" }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val doc = Jsoup.parse(fetchText("$BASE_URL/home"), BASE_URL)
        val seen = mutableSetOf<String>()
        val items = doc.select("a[href^=/watch/]").mapNotNull { el ->
            val rel = el.attr("href").substringBefore('?').substringBefore('#')
            val fullSlug = rel.removePrefix("/watch/").substringBefore('/')
            if (fullSlug.isBlank() || !seen.add(fullSlug)) return@mapNotNull null
            val title = fullSlug.replace(Regex("-\\d+$"), "").replace('-', ' ')
            MediaSummary(
                sourceId = info.id,
                id = fullSlug,
                title = title,
                url = "$BASE_URL$rel",
                coverUrl = null,
            )
        }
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
        val body = fetchText("$BASE_URL/api/search?q=$enc")
        val arr = JSONObject(body).optJSONArray("results") ?: return PagedResult(emptyList(), page, false)
        val items = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optInt("id", 0)
                if (id <= 0) continue
                val titleObj = obj.optJSONObject("title")
                val title = titleObj?.optString("english")?.ifBlank { null }
                    ?: titleObj?.optString("romaji")?.ifBlank { null }
                    ?: "Anime $id"
                val slug = "${slugify(title)}-$id"
                val rawCover = obj.optJSONObject("coverImage")?.optString("large").orEmpty()
                val cover = when {
                    rawCover.isBlank() -> null
                    rawCover.startsWith("http") -> rawCover
                    else -> "$BASE_URL/${rawCover.trimStart('/')}"
                }
                add(
                    MediaSummary(
                        sourceId = info.id,
                        id = id.toString(),
                        title = title,
                        url = "$BASE_URL/watch/$slug/ep-1",
                        coverUrl = cover,
                    ),
                )
            }
        }
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val fullUrl = if (url.startsWith("http")) url else "$BASE_URL/${url.trimStart('/')}"
        val doc = Jsoup.parse(fetchText(fullUrl), BASE_URL)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        val cover = doc.selectFirst("meta[property=og:image]")?.attr("content")
            ?.takeIf { it.isNotBlank() }
        val desc = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.ifBlank { null }
        return MediaDetails(
            sourceId = info.id,
            id = itemId.ifBlank { fullUrl.removePrefix(BASE_URL).trim('/') },
            title = title,
            url = fullUrl,
            coverUrl = cover,
            description = desc,
            status = null,
            genres = emptyList(),
        )
    }

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> {
        val fullUrl = if (url.startsWith("http")) url else "$BASE_URL/${url.trimStart('/')}"
        val doc = Jsoup.parse(fetchText(fullUrl), BASE_URL)
        val seen = mutableSetOf<String>()
        val numRe = Regex("""/ep-(\d+)""", RegexOption.IGNORE_CASE)
        return doc.select("a[href^=/watch/]").mapNotNull { el ->
            val rel = el.attr("href").substringBefore('?').substringBefore('#')
            val m = numRe.find(rel) ?: return@mapNotNull null
            val epUrl = "$BASE_URL$rel"
            if (!seen.add(epUrl)) return@mapNotNull null
            val num = m.groupValues[1].toDoubleOrNull()
            EpisodeItem(
                id = "ep-${m.groupValues[1]}",
                title = "Episode ${m.groupValues[1]}",
                url = epUrl,
                number = num,
            )
        }.sortedBy { it.number ?: Double.MAX_VALUE }
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://aniwave.cx"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
