package eu.kanade.tachiyomi.animeextension.id.muvipro

import android.app.Application
import android.content.SharedPreferences
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animeextension.lib.BaseParsedAnimeSource
import eu.kanade.tachiyomi.animeextension.lib.ExtensionUtils
import eu.kanade.tachiyomi.animeextension.lib.extractor.PlayerTabResolver
import eu.kanade.tachiyomi.animeextension.lib.extractor.StreamExtractorPipeline
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class Muvipro : BaseParsedAnimeSource() {

    companion object {
        const val DEFAULT_BASE_URL = "https://filmlayarkaca21.xyz"
        private const val PREF_BASE_URL_KEY = "pref_muvipro_base_url"

        private val MIRRORS = arrayOf(
            "filmlayarkaca21.xyz" to "https://filmlayarkaca21.xyz",
            "indoxxidlix.global" to "https://indoxxidlix.global",
            "lk21layarkaca21film.live" to "https://lk21layarkaca21film.live",
            "idlix.casa" to "https://idlix.casa",
            "klikxxi.stream" to "https://klikxxi.stream",
        )
    }

    override val name = "Muvipro Film"
    override val defaultBaseUrl = DEFAULT_BASE_URL
    override val lang = "id"
    override val supportsLatest = true

    override val baseUrl: String
        get() {
            val custom = preferences.getString(
                eu.kanade.tachiyomi.animeextension.lib.BaseUrlConfig.PREF_CUSTOM_BASE_URL_KEY,
                null,
            )
            val preset = preferences.getString(PREF_BASE_URL_KEY, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
            return eu.kanade.tachiyomi.animeextension.lib.BaseUrlConfig.sanitizeCustomBaseUrl(custom, preset)
        }

    private val extractorPipeline by lazy {
        StreamExtractorPipeline(client = client, baseHeaders = headers)
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val mirrorPref = ListPreference(screen.context).apply {
            key = PREF_BASE_URL_KEY
            title = "Mirror Domain Preset"
            summary = "%s (mulai ulang aplikasi jika domain belum berubah)"
            entries = MIRRORS.map { it.first }.toTypedArray()
            entryValues = MIRRORS.map { it.second }.toTypedArray()
            setDefaultValue(DEFAULT_BASE_URL)
        }
        screen.addPreference(mirrorPref)
        super.setupPreferenceScreen(screen)
    }

    override fun popularAnimeSelector() = "article.item-infinite[itemtype*=Movie], article.item-infinite"

    override fun fallbackAnimeSelectors() = listOf("article.item", "article:has(a[href] img)", ".item-movie")

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/page/$page/?orderby=popular", headers)

    override fun popularAnimeFromElement(element: Element): SAnime {
        val link = element.selectFirst("a[itemprop=url], a[href]") ?: return SAnime.create()
        val img = element.selectFirst("img")
        val rawTitle = link.attr("title")
            .ifBlank { element.selectFirst("h2, h3, [itemprop=name]")?.text().orEmpty() }
            .ifBlank { img?.attr("alt").orEmpty() }
        return SAnime.create().apply {
            setUrlWithoutDomain(link.absUrl("href"))
            title = rawTitle.trim()
            thumbnail_url = ExtensionUtils.cleanImageUrl(img, baseUrl)
        }
    }

    override fun popularAnimeNextPageSelector() = "a.next.page-numbers, link[rel=next]"

    override fun latestUpdatesSelector() = popularAnimeSelector()

    override fun latestUpdatesRequest(page: Int): Request =
        GET("$baseUrl/page/$page/", headers)

    override fun latestUpdatesFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun latestUpdatesNextPageSelector() = popularAnimeNextPageSelector()

    override fun searchAnimeSelector() = popularAnimeSelector()

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val cleanQuery = query.trim()
        val genreSlug = filters.filterIsInstance<GenreFilter>().firstOrNull()?.selectedSlug()
        val orderBy = filters.filterIsInstance<OrderFilter>().firstOrNull()?.selectedValue()

        val url = if (cleanQuery.isEmpty() && !genreSlug.isNullOrBlank()) {
            "$baseUrl/genre/$genreSlug/page/$page/".toHttpUrl().newBuilder().apply {
                if (!orderBy.isNullOrBlank()) addQueryParameter("orderby", orderBy)
            }.build()
        } else {
            "$baseUrl/page/$page/".toHttpUrl().newBuilder().apply {
                if (cleanQuery.isNotEmpty()) addQueryParameter("s", cleanQuery)
                if (!orderBy.isNullOrBlank()) addQueryParameter("orderby", orderBy)
            }.build()
        }
        return GET(url, headers)
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(
        GenreFilter(),
        OrderFilter(),
    )

    override fun searchAnimeFromElement(element: Element): SAnime = popularAnimeFromElement(element)
    override fun searchAnimeNextPageSelector() = popularAnimeNextPageSelector()

    override fun animeDetailsParse(document: Document): SAnime {
        val meta = ExtensionUtils.parseOgDetails(
            document,
            "span[itemprop=genre] a, a[rel='category tag']",
            document.location(),
        )
        return ExtensionUtils.applyMeta(SAnime.create(), meta)
    }

    override fun episodeListSelector() = "div.gmr-listseries a"

    override fun episodeListParse(response: Response): List<SEpisode> {
        val pageUrl = response.request.url.toString()
        val doc = response.use { Jsoup.parse(it.body?.string().orEmpty(), pageUrl) }
        val items = doc.select(episodeListSelector())
        if (items.isEmpty()) {
            return listOf(
                SEpisode.create().apply {
                    setUrlWithoutDomain(pageUrl)
                    name = "Full Movie"
                    episode_number = 1f
                },
            )
        }
        return items.mapIndexed { idx, el ->
            episodeFromElement(el).apply {
                episode_number = ExtensionUtils.extractEpisodeNumber(name, (idx + 1).toFloat())
            }
        }.reversed()
    }

    override fun episodeFromElement(element: Element): SEpisode = SEpisode.create().apply {
        setUrlWithoutDomain(element.absUrl("href"))
        name = element.text().trim().ifBlank { "Episode" }
    }

    override fun videoListParse(response: Response): List<Video> {
        val pageUrl = response.request.url.toString()
        val html = response.use { it.body?.string().orEmpty() }
        val ajaxTabs = PlayerTabResolver.resolveIdMuviAjaxTabs(html, pageUrl, client, headers)
        val result = extractorPipeline.extractWithDiagnostics(html, pageUrl, extraCandidates = ajaxTabs)
        if (result.streams.isEmpty()) {
            throw Exception(result.formatDiagnosticError("Muvipro Film ($baseUrl)"))
        }
        return ExtensionUtils.toAniyomiVideos(result.streams)
    }

    override fun videoListSelector() = throw UnsupportedOperationException()
    override fun videoFromElement(element: Element): Video = throw UnsupportedOperationException()
    override fun videoUrlParse(document: Document): String = throw UnsupportedOperationException()

    private class GenreFilter : AnimeFilter.Select<String>(
        "Genre (saat kolom cari kosong)",
        arrayOf("Semua", "Action", "Adventure", "Animation", "Comedy", "Crime", "Drama", "Horror", "Romance", "Sci-Fi", "Thriller"),
    ) {
        private val slugs = arrayOf("", "action", "adventure", "animation", "comedy", "crime", "drama", "horror", "romance", "sci-fi", "thriller")
        fun selectedSlug(): String = slugs[state]
    }

    private class OrderFilter : AnimeFilter.Select<String>(
        "Urutkan",
        arrayOf("Default", "Populer", "Terbaru", "Judul"),
    ) {
        fun selectedValue(): String = when (state) {
            1 -> "popular"
            2 -> "date"
            3 -> "title"
            else -> ""
        }
    }
}
