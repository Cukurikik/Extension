package id.cukurikik.media

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import id.cukurikik.core.model.StreamSource
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class WebViewResolveResult(
    val stream: StreamSource? = null,
    val cookies: String? = null,
    val finalUrl: String? = null,
    val timedOut: Boolean = false,
)

/**
 * Fallback WebView resolver for Cloudflare-challenged or JS/AES-SPA embed hosts (e.g. Byse, Puterin).
 * Captures clearance cookies and intercepts live `.m3u8` / `.mp4` network requests automatically.
 */
class WebViewStreamResolver(
    private val timeoutMs: Long = 20_000L,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun resolve(
        context: Context,
        targetUrl: String,
        referer: String? = null,
        userAgent: String? = null,
    ): WebViewResolveResult = suspendCancellableCoroutine { continuation ->
        val completed = AtomicBoolean(false)
        var webView: WebView? = null

        val timeoutRunnable = Runnable {
            if (completed.compareAndSet(false, true)) {
                val cookies = runCatching { CookieManager.getInstance().getCookie(targetUrl) }.getOrNull()
                cleanup(webView)
                continuation.resume(WebViewResolveResult(cookies = cookies, finalUrl = webView?.url, timedOut = true))
            }
        }

        mainHandler.post {
            if (completed.get()) return@post
            val instance = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                if (!userAgent.isNullOrBlank()) {
                    settings.userAgentString = userAgent
                }
            }
            webView = instance
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(instance, true)

            instance.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString().orEmpty()
                    if (isCandidateStreamUrl(reqUrl) && completed.compareAndSet(false, true)) {
                        val cookies = runCatching { CookieManager.getInstance().getCookie(reqUrl) }.getOrNull()
                        val headers = LinkedHashMap<String, String>()
                        request?.requestHeaders?.forEach { (k, v) ->
                            if (k.equals("Referer", true) || k.equals("Origin", true) || k.equals("User-Agent", true)) {
                                headers[k] = v
                            }
                        }
                        if (!headers.containsKey("Referer")) {
                            headers["Referer"] = referer ?: targetUrl
                        }
                        if (!cookies.isNullOrBlank()) {
                            headers["Cookie"] = cookies
                        }
                        val kind = if (reqUrl.substringBefore("?").endsWith(".m3u8", true)) "HLS" else "MP4"
                        val stream = StreamSource(
                            url = reqUrl,
                            quality = "WebView ($kind)",
                            headers = headers,
                            sourceHost = request?.url?.host,
                        )
                        mainHandler.post {
                            mainHandler.removeCallbacks(timeoutRunnable)
                            cleanup(instance)
                        }
                        continuation.resume(
                            WebViewResolveResult(stream = stream, cookies = cookies, finalUrl = targetUrl),
                        )
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }

            mainHandler.postDelayed(timeoutRunnable, timeoutMs)
            val extraHeaders = if (!referer.isNullOrBlank()) mapOf("Referer" to referer) else emptyMap()
            instance.loadUrl(targetUrl, extraHeaders)
        }

        continuation.invokeOnCancellation {
            if (completed.compareAndSet(false, true)) {
                mainHandler.post {
                    mainHandler.removeCallbacks(timeoutRunnable)
                    cleanup(webView)
                }
            }
        }
    }

    private fun cleanup(webView: WebView?) {
        runCatching {
            webView?.stopLoading()
            webView?.loadUrl("about:blank")
            webView?.destroy()
        }
    }

    companion object {
        internal fun isCandidateStreamUrl(url: String): Boolean {
            val clean = url.substringBefore("?").substringBefore("#").lowercase()
            if (!clean.endsWith(".m3u8") && !clean.endsWith(".mp4")) return false
            if (clean.contains("trailer") || clean.contains("preview") || clean.contains("vast") || clean.contains("/ads/")) {
                return false
            }
            return clean.startsWith("http://") || clean.startsWith("https://")
        }
    }
}
