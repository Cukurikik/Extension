package id.cukurikik.core.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

open class CloudflareChallengeException(
    val host: String,
    val statusCode: Int,
) : IOException(
    "Diblokir oleh tantangan Cloudflare (HTTP $statusCode) di $host. " +
        "Buka situs melalui WebView untuk verifikasi lalu coba lagi.",
)

object CoreCloudflareDetector {

    private val CHALLENGE_MARKERS = listOf(
        "just a moment...",
        "checking your browser",
        "cf-chl-bypass",
        "attention required! | cloudflare",
        "_cf_chl_opt",
        "turnstile",
        "ddos-guard",
    )

    fun isChallenge(statusCode: Int, cfMitigatedHeader: String?, bodySnippet: String): Boolean {
        if (cfMitigatedHeader?.equals("challenge", ignoreCase = true) == true) return true
        if (statusCode != 403 && statusCode != 503 && statusCode != 429) return false
        val lower = bodySnippet.lowercase()
        return CHALLENGE_MARKERS.any { lower.contains(it) }
    }

    fun throwIfChallenge(body: String, pageUrl: String, statusCode: Int = 403) {
        val sample = body.take(8192)
        val host = pageUrl.toHttpUrlOrNull()?.host ?: pageUrl
        if (isChallenge(statusCode, null, sample)) {
            throw CloudflareChallengeException(host, statusCode)
        }
    }
}

/**
 * Adds bounded retry/backoff for idempotent GET/HEAD requests on transient 429/502/503/504 errors
 * and raises an actionable CloudflareChallengeException when an anti-bot challenge is detected.
 */
open class CoreNetworkHardeningInterceptor(
    private val maxRetries: Int = 2,
    private val retryDelayMs: Long = 350L,
    private val onChallenge: ((host: String, statusCode: Int) -> IOException)? = null,
) : Interceptor {

    private val retryableCodes = setOf(429, 502, 503, 504)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val isIdempotent = request.method.equals("GET", ignoreCase = true) ||
            request.method.equals("HEAD", ignoreCase = true)

        var attempt = 0
        var response = chain.proceed(request)

        while (isIdempotent && attempt < maxRetries && response.code in retryableCodes) {
            val snippet = runCatching { response.peekBody(4096).string() }.getOrDefault("")
            val cfHeader = response.header("cf-mitigated")
            if (CoreCloudflareDetector.isChallenge(response.code, cfHeader, snippet)) {
                val host = request.url.host
                val code = response.code
                response.close()
                throw buildChallengeException(host, code)
            }

            val retryAfterSeconds = response.header("Retry-After")?.toLongOrNull()
            val delayMs = if (retryAfterSeconds != null && retryAfterSeconds in 0..3) {
                retryAfterSeconds * 1000L
            } else {
                retryDelayMs * (attempt + 1)
            }
            response.close()
            if (delayMs > 0L) {
                runCatching { Thread.sleep(delayMs) }
            }
            attempt++
            response = chain.proceed(request)
        }

        if (response.code == 403 || response.code == 503) {
            val snippet = runCatching { response.peekBody(8192).string() }.getOrDefault("")
            val cfHeader = response.header("cf-mitigated")
            if (CoreCloudflareDetector.isChallenge(response.code, cfHeader, snippet)) {
                val host = request.url.host
                val code = response.code
                response.close()
                throw buildChallengeException(host, code)
            }
        }

        return response
    }

    private fun buildChallengeException(host: String, statusCode: Int): IOException =
        onChallenge?.invoke(host, statusCode) ?: CloudflareChallengeException(host, statusCode)
}

object CoreBaseUrlConfig {

    const val PREF_CUSTOM_BASE_URL_KEY = "pref_custom_base_url"

    fun sanitizeCustomBaseUrl(raw: String?, defaultBaseUrl: String): String {
        val fallback = defaultBaseUrl.trim().trimEnd('/')
        val candidate = raw?.trim()?.trimEnd('/').orEmpty()
        if (candidate.isEmpty()) return fallback
        val parsed = candidate.toHttpUrlOrNull() ?: return fallback
        if (parsed.scheme != "http" && parsed.scheme != "https") return fallback
        if (parsed.host.isBlank()) return fallback
        return candidate
    }
}
