package eu.kanade.tachiyomi.animeextension.lib

import id.cukurikik.core.network.CloudflareChallengeException as CoreCloudflareChallengeException
import id.cukurikik.core.network.CoreBaseUrlConfig
import id.cukurikik.core.network.CoreCloudflareDetector
import id.cukurikik.core.network.CoreNetworkHardeningInterceptor

class CloudflareChallengeException(
    host: String,
    statusCode: Int,
) : CoreCloudflareChallengeException(host, statusCode)

object CloudflareDetector {

    fun isChallenge(statusCode: Int, cfMitigatedHeader: String?, bodySnippet: String): Boolean =
        CoreCloudflareDetector.isChallenge(statusCode, cfMitigatedHeader, bodySnippet)

    fun throwIfChallenge(body: String, pageUrl: String, statusCode: Int = 403) {
        try {
            CoreCloudflareDetector.throwIfChallenge(body, pageUrl, statusCode)
        } catch (cf: CoreCloudflareChallengeException) {
            throw CloudflareChallengeException(cf.host, cf.statusCode)
        }
    }
}

/**
 * Adds bounded retry/backoff for idempotent GET requests on transient 429/502/503/504 errors
 * and raises an actionable CloudflareChallengeException when an anti-bot challenge is detected.
 */
class NetworkHardeningInterceptor(
    maxRetries: Int = 2,
    retryDelayMs: Long = 350L,
) : CoreNetworkHardeningInterceptor(
    maxRetries = maxRetries,
    retryDelayMs = retryDelayMs,
    onChallenge = { host, code -> CloudflareChallengeException(host, code) },
)

object BaseUrlConfig {

    const val PREF_CUSTOM_BASE_URL_KEY = CoreBaseUrlConfig.PREF_CUSTOM_BASE_URL_KEY

    fun sanitizeCustomBaseUrl(raw: String?, defaultBaseUrl: String): String =
        CoreBaseUrlConfig.sanitizeCustomBaseUrl(raw, defaultBaseUrl)
}
