package eu.kanade.tachiyomi.animeextension.lib

import eu.kanade.tachiyomi.animeextension.lib.extractor.PlayerTabResolver
import eu.kanade.tachiyomi.animeextension.lib.extractor.StreamExtractorPipeline
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class NetworkHardeningTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient.Builder()
            .addInterceptor(NetworkHardeningInterceptor(maxRetries = 2, retryDelayMs = 10L))
            .build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun interceptor_retriesTransient429And503ForGetRequests() {
        server.enqueue(MockResponse().setResponseCode(429).setBody("Too many requests"))
        server.enqueue(MockResponse().setResponseCode(503).setBody("Temporary outage"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("OK"))

        val body = client.newCall(Request.Builder().url(server.url("/catalog")).build())
            .execute()
            .use { res ->
                assertEquals(200, res.code)
                res.body?.string()
            }

        assertEquals("OK", body)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun interceptor_doesNotRetryNonIdempotentPostRequests() {
        server.enqueue(MockResponse().setResponseCode(503).setBody("Unavailable"))

        val req = Request.Builder()
            .url(server.url("/wp-admin/admin-ajax.php"))
            .post("action=test".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .build()
        client.newCall(req).execute().use { res ->
            assertEquals(503, res.code)
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun interceptor_throwsClearCloudflareChallengeException() {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setHeader("cf-mitigated", "challenge")
                .setBody("<html><title>Just a moment...</title></html>"),
        )

        try {
            client.newCall(Request.Builder().url(server.url("/watch")).build()).execute().close()
            fail("Expected CloudflareChallengeException")
        } catch (e: CloudflareChallengeException) {
            assertTrue(e.message.orEmpty().contains("Cloudflare"))
            assertTrue(e.message.orEmpty().contains("WebView"))
        }
    }

    @Test
    fun baseUrlConfig_sanitizesValidUrlsAndFallsBackOnInvalid() {
        val defaultUrl = "https://yomi.to"
        assertEquals("https://yomi.to", BaseUrlConfig.sanitizeCustomBaseUrl("", defaultUrl))
        assertEquals("https://yomi.to", BaseUrlConfig.sanitizeCustomBaseUrl("   ", defaultUrl))
        assertEquals("https://mirror.yomi.example", BaseUrlConfig.sanitizeCustomBaseUrl("https://mirror.yomi.example/", defaultUrl))
        assertEquals("https://yomi.to", BaseUrlConfig.sanitizeCustomBaseUrl("ftp://invalid.host", defaultUrl))
        assertEquals("https://yomi.to", BaseUrlConfig.sanitizeCustomBaseUrl("not-a-url", defaultUrl))
    }

    @Test
    fun playerTabResolver_picksUpDataUrlDataLinkAndSkipsLazyImages() {
        val html = """
            <div>
              <img data-src="https://img.example.com/poster.jpg" />
              <button data-server="Alt 1" data-url="https://srv1.example.com/e/1">1</button>
              <a data-label="Alt 2" data-link="//srv2.example.com/e/2">2</a>
              <span data-src-player="https://srv3.example.com/e/3">3</span>
            </div>
        """.trimIndent()

        val found = PlayerTabResolver.extractServerCandidates(html, "https://drakorid.to/drama")
        assertEquals(
            listOf(
                "https://srv1.example.com/e/1",
                "https://srv2.example.com/e/2",
                "https://srv3.example.com/e/3",
            ),
            found.map { it.url },
        )
    }

    @Test
    fun pipeline_distinguishesCloudflareBlockedHostInDiagnosticError() {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("<html><title>Just a moment...</title></html>"),
        )
        val baseUrl = server.url("/").toString().trimEnd('/')
        val pipeline = StreamExtractorPipeline(client, Headers.headersOf("User-Agent", "TestAgent/1.0"))
        val result = pipeline.extractWithDiagnostics(
            html = """<iframe src="$baseUrl/embed/cf"></iframe>""",
            pageUrl = "$baseUrl/watch/1",
        )

        assertTrue(result.streams.isEmpty())
        assertTrue(result.blockedHosts.contains("localhost"))
        val msg = result.formatDiagnosticError("AniWatch")
        assertTrue(msg.contains("terhalang Cloudflare"))
        assertTrue(msg.contains("localhost"))
    }
}
