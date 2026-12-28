package eu.kanade.tachiyomi.animeextension.lib

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup

data class WpParsedItem(
    val link: String,
    val title: String,
    val thumbnailUrl: String?,
    val excerpt: String?,
    val genres: List<String>,
)

data class WpParsedPage(
    val items: List<WpParsedItem>,
    val hasNextPage: Boolean,
)

/**
 * Shared parser for WordPress REST v2 post endpoints with filtering to exclude
 * non-movie/non-video utility posts (news, notices, privacy/DMCA pages, etc.).
 */
object WpPostsParser {

    private val json = Json { ignoreUnknownKeys = true }

    private val NON_MEDIA_SLUGS = listOf(
        "privacy-policy",
        "disclaimer",
        "dmca",
        "contact",
        "tentang-kami",
        "cara-nonton",
        "cara-download",
        "pengumuman",
        "request-film",
        "jadwal",
    )

    private val NON_MEDIA_CATEGORIES = setOf(
        "pengumuman",
        "announcement",
        "berita",
        "news",
        "artikel",
        "article",
        "blog",
        "tutorial",
        "info",
    )

    fun parsePostsPage(
        body: String,
        perPage: Int = 20,
        filterNonMedia: Boolean = true,
    ): WpParsedPage {
        val trimmed = body.trim()
        if (!trimmed.startsWith("[")) {
            return WpParsedPage(emptyList(), false)
        }
        val array = runCatching { json.parseToJsonElement(trimmed).jsonArray }
            .getOrNull() ?: return WpParsedPage(emptyList(), false)

        val items = array.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val link = obj["link"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
            val rawTitle = obj["title"]?.jsonObject?.get("rendered")?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val slug = obj["slug"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val excerptHtml = obj["excerpt"]?.jsonObject?.get("rendered")?.jsonPrimitive?.contentOrNull
            val genres = extractCategories(obj)
            val cover = extractFeaturedMedia(obj)

            if (filterNonMedia && !isLikelyMediaPost(slug, rawTitle, genres, cover)) {
                return@mapNotNull null
            }

            val cleanTitle = Jsoup.parse(rawTitle).text().trim()
            if (cleanTitle.isEmpty()) return@mapNotNull null

            val cleanExcerpt = excerptHtml?.let { Jsoup.parse(it).text().trim() }?.ifBlank { null }
            WpParsedItem(
                link = link,
                title = cleanTitle,
                thumbnailUrl = cover,
                excerpt = cleanExcerpt,
                genres = genres,
            )
        }

        // Check raw array count so filtered non-media posts do not prematurely kill pagination.
        return WpParsedPage(
            items = items,
            hasNextPage = array.size >= perPage,
        )
    }

    internal fun isLikelyMediaPost(
        slug: String,
        rawTitle: String,
        categories: List<String>,
        thumbnailUrl: String?,
    ): Boolean {
        val lowerSlug = slug.lowercase()
        val lowerTitle = rawTitle.lowercase()
        if (NON_MEDIA_SLUGS.any { lowerSlug.contains(it) || lowerTitle.contains(it.replace("-", " ")) }) {
            return false
        }
        if (categories.isNotEmpty() && categories.all { it.lowercase() in NON_MEDIA_CATEGORIES }) {
            return false
        }
        if (thumbnailUrl.isNullOrBlank() && categories.any { it.lowercase() in NON_MEDIA_CATEGORIES }) {
            return false
        }
        return true
    }

    private fun extractFeaturedMedia(obj: JsonObject): String? {
        val embedded = obj["_embedded"] as? JsonObject ?: return null
        val media = embedded["wp:featuredmedia"] as? JsonArray ?: return null
        val first = media.firstOrNull() as? JsonObject ?: return null
        return first["source_url"]?.jsonPrimitive?.contentOrNull?.let {
            ExtensionUtils.normalizeUrl(it)
        }
    }

    private fun extractCategories(obj: JsonObject): List<String> {
        val embedded = obj["_embedded"] as? JsonObject ?: return emptyList()
        val terms = embedded["wp:term"] as? JsonArray ?: return emptyList()
        val result = mutableListOf<String>()
        for (group in terms) {
            val arr = group as? JsonArray ?: continue
            for (term in arr) {
                val termObj = term as? JsonObject ?: continue
                val taxonomy = termObj["taxonomy"]?.jsonPrimitive?.contentOrNull
                if (taxonomy == "category" || taxonomy == "genre") {
                    termObj["name"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let(result::add)
                }
            }
        }
        return result.distinct()
    }
}
