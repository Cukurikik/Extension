package id.cukurikik.core.model

import kotlinx.serialization.Serializable

@Serializable
data class CatalogItem(
    val id: String,
    val title: String,
    val url: String,
    val thumbnailUrl: String? = null,
    val subtitle: String? = null,
    val badge: String? = null,
)

@Serializable
data class CatalogPage(
    val items: List<CatalogItem>,
    val hasNextPage: Boolean = false,
)

@Serializable
data class EpisodeItem(
    val id: String,
    val name: String,
    val url: String,
    val episodeNumber: Float = 1f,
    val dateText: String? = null,
)

@Serializable
data class SubtitleTrack(
    val url: String,
    val language: String,
)

@Serializable
data class StreamSource(
    val url: String,
    val quality: String,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<SubtitleTrack> = emptyList(),
    val isOffline: Boolean = false,
    val sourceHost: String? = null,
)

@Serializable
data class ChallengeSignal(
    val host: String,
    val statusCode: Int,
    val reason: String,
    val fallbackUrl: String,
    val requiresWebView: Boolean = true,
)

@Serializable
data class SourceHealthStatus(
    val sourceId: String,
    val activeUrl: String,
    val httpCode: Int = 0,
    val cardCount: Int = 0,
    val isChallenge: Boolean = false,
    val latencyMs: Long = 0L,
    val checkedAtEpochMs: Long = 0L,
    val error: String? = null,
) {
    val isHealthy: Boolean
        get() = httpCode in 200..299 && !isChallenge && cardCount > 0 && error == null
}

@Serializable
data class ExtractionOutcome(
    val streams: List<StreamSource> = emptyList(),
    val triedHosts: List<String> = emptyList(),
    val failedHosts: List<String> = emptyList(),
    val challengeSignals: List<ChallengeSignal> = emptyList(),
) {
    val requiresWebViewFallback: Boolean
        get() = streams.isEmpty() && challengeSignals.any { it.requiresWebView }
}

/**
 * Platform-neutral media source contract independent from Aniyomi/Android SDK.
 */
interface MediaSourceProvider {
    val sourceId: String
    val displayName: String
    val language: String
    val defaultBaseUrl: String

    fun fetchPopular(page: Int): CatalogPage
    fun fetchLatest(page: Int): CatalogPage
    fun search(query: String, page: Int): CatalogPage
    fun fetchEpisodes(itemUrl: String): List<EpisodeItem>
    fun resolveStreams(episodeUrl: String): ExtractionOutcome
}

interface HealthCheckableSource {
    val sourceId: String
    fun checkHealth(candidateBaseUrl: String): SourceHealthStatus
}
