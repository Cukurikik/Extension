package com.hutatsu.extension.anime.tutturunime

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
import org.jsoup.Jsoup
import java.net.URLEncoder

class TutturuNimeExtensionService : HutatsuExtensionService() {

    private val client = OkHttpClient()

    override fun provideExtensionInfo(): ExtensionInfo = ExtensionInfo(
        id = "tutturunime",
        name = "TutturuNime",
        packageName = packageName,
        versionName = "1.0.0",
        versionCode = 1L,
        category = ExtensionCategory.ANIME,
        language = "id",
        description = "TutturuNime (tutturunime.my.id) Next.js catalog/details/episodes provider",
        capabilities = setOf(
            ExtensionCapability.POPULAR,
            ExtensionCapability.SEARCH,
            ExtensionCapability.DETAILS,
            ExtensionCapability.EPISODES,
        ),
    )

    override fun provideSources(): List<BaseSource> = listOf(TutturuNimeSource(client))
}

private class TutturuNimeSource(private val client: OkHttpClient) : AnimeSource {

    override val info = SourceEntry(
        id = "tutturunime",
        name = "TutturuNime",
        baseUrl = BASE_URL,
        language = "id",
        category = ExtensionCategory.ANIME,
    )

    private fun fetchHtml(url: String, referer: String = "$BASE_URL/"): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", referer)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("TutturuNime HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun parseNextData(html: String): JSONObject? {
        val script = Jsoup.parse(html).selectFirst("script#__NEXT_DATA__")?.data() ?: return null
        return runCatching { JSONObject(script) }.getOrNull()
    }

    private fun slugToAnimeUrl(slug: String): String {
        val clean = slug.trim('/')
        if (clean.startsWith("http://") || clean.startsWith("https://")) return clean
        if (clean.startsWith("anime/")) return "$BASE_URL/$clean"
        return "$BASE_URL/anime/$clean"
    }

    private fun normalizeItem(raw: JSONObject): MediaSummary? {
        val title = raw.optString("title").trim()
        val slug = raw.optString("slug").ifBlank { raw.optString("href").ifBlank { raw.optString("url") } }.trim()
        if (title.isBlank() || slug.isBlank()) return null
        val url = slugToAnimeUrl(slug)
        val id = slug.removePrefix(BASE_URL).trim('/')
        val cover = raw.optString("thumb")
            .ifBlank { raw.optString("thumbnail") }
            .ifBlank { raw.optString("poster") }
            .ifBlank { raw.optString("image") }
            .ifBlank { null }
        return MediaSummary(
            sourceId = info.id,
            id = id,
            title = title,
            url = url,
            coverUrl = cover,
        )
    }

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val path = if (page > 1) "/page/$page" else "/"
        val nd = parseNextData(fetchHtml("$BASE_URL$path")) ?: return PagedResult(emptyList(), page = page, hasNextPage = false)
        val data = nd.optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("data") ?: return PagedResult(emptyList(), page = page, hasNextPage = false)
        val ongoing = data.optJSONArray("ongoing") ?: JSONArray()
        val rekomen = data.optJSONArray("rekomen") ?: JSONArray()
        val seen = mutableSetOf<String>()
        val items = mutableListOf<MediaSummary>()
        for (arr in listOf(ongoing, rekomen)) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val item = normalizeItem(obj) ?: continue
                if (seen.add(item.id)) items.add(item)
            }
        }
        return PagedResult(items = items, page = page, hasNextPage = items.isNotEmpty())
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val q = query.trim()
        if (q.isEmpty()) return PagedResult(emptyList(), page = page, hasNextPage = false)
        val enc = URLEncoder.encode(q, "UTF-8")
        val nd = parseNextData(fetchHtml("$BASE_URL/search/$enc")) ?: return PagedResult(emptyList(), page = page, hasNextPage = false)
        val pp = nd.optJSONObject("props")?.optJSONObject("pageProps") ?: return PagedResult(emptyList(), page = page, hasNextPage = false)
        val list = pp.optJSONArray("data")
            ?: pp.optJSONArray("results")
            ?: pp.optJSONArray("search")
            ?: pp.optJSONObject("data")?.optJSONArray("anime")
            ?: pp.optJSONObject("data")?.optJSONArray("results")
            ?: pp.optJSONObject("data")?.optJSONArray("ongoing")
            ?: JSONArray()
        val items = buildList {
            for (i in 0 until list.length()) {
                val obj = list.optJSONObject(i) ?: continue
                normalizeItem(obj)?.let(::add)
            }
        }
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        val fullUrl = if (url.startsWith("http")) url else slugToAnimeUrl(url)
        val nd = parseNextData(fetchHtml(fullUrl))
        val pp = nd?.optJSONObject("props")?.optJSONObject("pageProps")
        val det = pp?.optJSONObject("detail") ?: pp?.optJSONObject("data")
        val infoObj = det?.optJSONObject("info")
        val title = det?.optString("originalTitle")
            ?.ifBlank { det.optString("title") }
            ?.ifBlank { infoObj?.optString("Title").orEmpty() }
            .orEmpty()
        val cover = det?.optString("thumb")?.ifBlank { det.optString("thumbnail") }?.ifBlank { null }
        val desc = det?.optString("sinopsis")
            ?.ifBlank { det.optString("synopsis") }
            ?.ifBlank { det.optString("description") }
            ?.ifBlank { null }
        val status = infoObj?.optString("Status")?.ifBlank { infoObj.optString("status") }?.ifBlank { null }
        val genres = buildList {
            val gArr = det?.optJSONArray("genre") ?: JSONArray()
            for (i in 0 until gArr.length()) {
                val v = gArr.opt(i)
                when (v) {
                    is String -> if (v.isNotBlank()) add(v)
                    is JSONObject -> v.optString("name").ifBlank { v.optString("title") }.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        return MediaDetails(
            sourceId = info.id,
            id = itemId.ifBlank { fullUrl.removePrefix(BASE_URL).trim('/') },
            title = title,
            url = fullUrl,
            coverUrl = cover,
            description = desc,
            status = status,
            genres = genres,
        )
    }

    override suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem> {
        val fullUrl = if (url.startsWith("http")) url else slugToAnimeUrl(url)
        val nd = parseNextData(fetchHtml(fullUrl)) ?: return emptyList()
        val pp = nd.optJSONObject("props")?.optJSONObject("pageProps") ?: return emptyList()
        val det = pp.optJSONObject("detail") ?: pp.optJSONObject("data") ?: return emptyList()
        val rawEps = det.optJSONArray("linkEpisode") ?: det.optJSONArray("episodes") ?: return emptyList()
        val out = mutableListOf<EpisodeItem>()
        for (i in 0 until rawEps.length()) {
            val ep = rawEps.optJSONObject(i) ?: continue
            val epSlug = ep.optString("slug").ifBlank { ep.optString("href").ifBlank { ep.optString("url") } }.trim()
            val epUrl = when {
                epSlug.isBlank() -> ""
                epSlug.startsWith("http") -> epSlug
                else -> "$BASE_URL/watch/${epSlug.trim('/')}"
            }
            val epTitle = ep.optString("episode").ifBlank { ep.optString("title") }.ifBlank { "Episode ${i + 1}" }
            val num = Regex("""(\d+(?:\.\d+)?)""").find(epTitle)?.groupValues?.get(1)?.toDoubleOrNull() ?: (i + 1).toDouble()
            out.add(
                EpisodeItem(
                    id = epSlug.trim('/').ifBlank { "${i + 1}" },
                    title = epTitle,
                    url = epUrl,
                    number = num,
                ),
            )
        }
        return out
    }

    override suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem> =
        emptyList()

    private companion object {
        const val BASE_URL = "https://tutturunime.my.id"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
