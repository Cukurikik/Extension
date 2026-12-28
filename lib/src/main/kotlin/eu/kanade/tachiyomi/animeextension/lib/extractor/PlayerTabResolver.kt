package eu.kanade.tachiyomi.animeextension.lib.extractor

import eu.kanade.tachiyomi.animeextension.lib.ExtensionUtils
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

data class ServerCandidate(
    val url: String,
    val label: String,
)

/**
 * Resolves multi-server player buttons (`data-embed`, `data-server`, etc.) and
 * `idmuvi-core` WordPress AJAX tabs (`admin-ajax.php?action=muvipro_player_content`).
 */
object PlayerTabResolver {

    private val POST_ID_REGEX = Regex("""postid-(\d+)|data-id=["'](\d+)["']|"post_id"\s*:\s*["']?(\d+)""", RegexOption.IGNORE_CASE)
    private val TAB_ID_REGEX = Regex("""#?(player\d+|tab\d+)""", RegexOption.IGNORE_CASE)

    fun extractServerCandidates(html: String, pageUrl: String): List<ServerCandidate> {
        val doc = Jsoup.parse(html, pageUrl)
        val candidates = mutableListOf<ServerCandidate>()

        val serverAttrs = listOf(
            "data-embed",
            "data-video",
            "data-player",
            "data-iframe",
            "data-server-url",
            "data-url",
            "data-link",
            "data-src-player",
            "data-src",
        )
        val cssQuery = serverAttrs.joinToString(", ") { "[$it]" }

        doc.select(cssQuery).forEach { el ->
            val label = el.attr("data-server")
                .ifBlank { el.attr("data-label") }
                .ifBlank { el.text().trim() }
                .take(32)
                .ifBlank { "Server" }
            for (attr in serverAttrs) {
                val raw = el.attr(attr).trim()
                if (raw.isEmpty()) continue
                if (raw.contains("<iframe", ignoreCase = true)) {
                    MediaParser.extractIframeCandidates(raw, pageUrl).forEach { url ->
                        candidates.add(ServerCandidate(url, label))
                    }
                } else {
                    val lower = raw.lowercase()
                    if (
                        attr == "data-src" &&
                        el.tagName().equals("img", ignoreCase = true)
                    ) {
                        continue
                    }
                    if (
                        lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                        lower.endsWith(".png") || lower.endsWith(".webp") ||
                        lower.endsWith(".gif") || lower.endsWith(".svg")
                    ) {
                        continue
                    }
                    ExtensionUtils.normalizeUrl(raw, pageUrl)?.let { url ->
                        if (!ExtensionUtils.isLikelyBlockedEmbed(url)) {
                            candidates.add(ServerCandidate(url, label))
                        }
                    }
                }
            }
        }

        // Fallback/supplement with standard iframe candidates from the page
        MediaParser.extractIframeCandidates(html, pageUrl).forEach { url ->
            val hostLabel = extractHostLabel(url)
            candidates.add(ServerCandidate(url, hostLabel))
        }

        return candidates.distinctBy { it.url }
    }

    /**
     * Resolves `idmuvi-core` player tabs (`ul.muvipro-player-tabs li a`) via WordPress AJAX endpoint.
     */
    fun resolveIdMuviAjaxTabs(
        html: String,
        pageUrl: String,
        client: OkHttpClient,
        baseHeaders: Headers,
        ajaxAction: String = "muvipro_player_content",
    ): List<ServerCandidate> {
        val baseHttpUrl = pageUrl.toHttpUrlOrNull() ?: return emptyList()
        val ajaxUrl = baseHttpUrl.resolve("/wp-admin/admin-ajax.php") ?: return emptyList()
        val doc = Jsoup.parse(html, pageUrl)

        val tabLinks = doc.select("ul.muvipro-player-tabs li a, .muvipro-player-tabs a, .gmr-server-widget a[data-id]")
        if (tabLinks.isEmpty()) return emptyList()

        val fallbackPostId = doc.selectFirst("#muvipro_player_content_id, [data-id]")
            ?.let { it.attr("data-id").ifBlank { it.attr("value") } }
            ?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
            ?: POST_ID_REGEX.find(html)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

        val resolved = mutableListOf<ServerCandidate>()
        val reqHeaders = baseHeaders.newBuilder()
            .set("Referer", pageUrl)
            .set("X-Requested-With", "XMLHttpRequest")
            .build()

        for ((idx, link) in tabLinks.withIndex()) {
            val postId = link.attr("data-id").takeIf { it.isNotBlank() && it.all(Char::isDigit) }
                ?: fallbackPostId
                ?: continue
            val tabAttr = link.attr("id")
                .ifBlank { link.attr("href") }
                .ifBlank { link.attr("data-tab") }
            val tabValue = TAB_ID_REGEX.find(tabAttr)?.groupValues?.getOrNull(1) ?: "player${idx + 1}"
            val serverLabel = link.text().trim().ifBlank { "Server ${idx + 1}" }

            val formBody = FormBody.Builder()
                .add("action", ajaxAction)
                .add("tab", tabValue)
                .add("post_id", postId)
                .build()

            val responseHtml = runCatching {
                client.newCall(
                    Request.Builder()
                        .url(ajaxUrl)
                        .headers(reqHeaders)
                        .post(formBody)
                        .build(),
                ).execute().use { res ->
                    if (res.isSuccessful) res.body?.string() else null
                }
            }.getOrNull() ?: continue

            MediaParser.extractIframeCandidates(responseHtml, pageUrl).forEach { embedUrl ->
                resolved.add(ServerCandidate(embedUrl, serverLabel))
            }
            MediaParser.extractDirectMediaFromHtml(responseHtml, pageUrl, pageUrl, serverLabel).forEach { stream ->
                resolved.add(ServerCandidate(stream.url, serverLabel))
            }
        }

        return resolved.distinctBy { it.url }
    }

    internal fun extractHostLabel(url: String): String =
        url.toHttpUrlOrNull()?.host
            ?.removePrefix("www.")
            ?.substringBefore(".")
            ?.replaceFirstChar { it.uppercase() }
            ?.ifBlank { "Embed" }
            ?: "Embed"
}
