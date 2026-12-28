package eu.kanade.tachiyomi.animeextension.lib.extractor

import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ExtendedExtractorsAndTabsTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private val headers = Headers.headersOf("User-Agent", "TestAgent/1.0")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun mixdropExtractor_unpacksWurl() {
        val baseUrl = server.url("/").toString().trimEnd('/')
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                <script>
                eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c.toString(a)+'\\b','g'),k[c]);return p}('0.1="//2.3.4/5/6.7?s=abc";',8,8,'MDCore|wurl|delivery|mixdrop|co|v|movie123|mp4'.split('|'),0,{}))
                </script>
                """.trimIndent(),
            ),
        )

        val streams = MixdropExtractor().extract("$baseUrl/e/movie123", "https://rebahinlk21.lol/", client, headers)
        assertEquals(1, streams.size)
        assertEquals("https://delivery.mixdrop.co/v/movie123.mp4?s=abc", streams.first().url)
        assertEquals("Mixdrop (MP4)", streams.first().quality)
    }

    @Test
    fun streamtapeExtractor_reconstructsRobotlinkUrl() {
        val baseUrl = server.url("/").toString().trimEnd('/')
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                <script>
                document.getElementById('robotlink').innerHTML = '//streamtape.com/get_' + ('XYZvideo?id=abc&expires=123').substring(3);
                </script>
                """.trimIndent(),
            ),
        )

        val streams = StreamtapeExtractor().extract("$baseUrl/e/abc", "https://bioskopkeren.top/", client, headers)
        assertEquals(1, streams.size)
        assertEquals("https://streamtape.com/get_video?id=abc&expires=123&stream=1", streams.first().url)
        assertEquals("Streamtape (MP4)", streams.first().quality)
    }

    @Test
    fun voeExtractor_followsRedirectAndDecodesBase64Hls() {
        val baseUrl = server.url("/").toString().trimEnd('/')
        // Base64 of: https://cdn.voe.test/hls/master.m3u8
        val b64 = "aHR0cHM6Ly9jZG4udm9lLnRlc3QvaGxzL21hc3Rlci5tM3U4"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/e/voe1" -> MockResponse().setResponseCode(200)
                        .setBody("""<script>window.location.href = '$baseUrl/e/voe1-real';</script>""")
                    "/e/voe1-real" -> MockResponse().setResponseCode(200)
                        .setBody("""<script>var sources = { 'hls': '$b64' };</script>""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val streams = VoeExtractor().extract("$baseUrl/e/voe1", "https://rebahinlk21.lol/", client, headers)
        assertEquals(1, streams.size)
        assertEquals("https://cdn.voe.test/hls/master.m3u8", streams.first().url)
        assertEquals("VOE (HLS)", streams.first().quality)
    }

    @Test
    fun luluvdoExtractor_extractsHlsStreamWithReferer() {
        val baseUrl = server.url("/").toString().trimEnd('/')
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """<script>jwplayer().setup({ file: "https://cdn.lulu.test/hls/video.m3u8" });</script>""",
            ),
        )

        val streams = LuluvdoExtractor().extract("$baseUrl/e/lulu9", "https://rebahinlk21.lol/", client, headers)
        assertEquals(1, streams.size)
        assertEquals("https://cdn.lulu.test/hls/video.m3u8", streams.first().url)
        assertEquals("$baseUrl/e/lulu9", streams.first().headers["Referer"])
    }

    @Test
    fun playerTabResolver_extractsMultiServerAndIdMuviAjaxTabs() {
        val baseUrl = server.url("/").toString().trimEnd('/')
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/wp-admin/admin-ajax.php" && request.method == "POST") {
                    val body = request.body.readUtf8()
                    return if (body.contains("tab=player1")) {
                        MockResponse().setResponseCode(200)
                            .setBody("""<iframe src="$baseUrl/embed/srv1"></iframe>""")
                    } else {
                        MockResponse().setResponseCode(200)
                            .setBody("""<iframe src="$baseUrl/embed/srv2"></iframe>""")
                    }
                }
                return MockResponse().setResponseCode(404)
            }
        }

        val html = """
            <html><body class="postid-420">
              <div class="server-list">
                <button data-server="Mirror Alpha" data-embed="https://alpha.example.com/e/1">Alpha</button>
              </div>
              <ul class="muvipro-player-tabs">
                <li><a id="player1" data-id="420" href="#player1">Server Utama</a></li>
                <li><a id="player2" data-id="420" href="#player2">Server Cadangan</a></li>
              </ul>
            </body></html>
        """.trimIndent()

        val buttonServers = PlayerTabResolver.extractServerCandidates(html, "$baseUrl/film/sample")
        assertEquals(1, buttonServers.size)
        assertEquals("Mirror Alpha", buttonServers.first().label)

        val ajaxServers = PlayerTabResolver.resolveIdMuviAjaxTabs(html, "$baseUrl/film/sample", client, headers)
        assertEquals(2, ajaxServers.size)
        assertEquals("$baseUrl/embed/srv1", ajaxServers[0].url)
        assertEquals("Server Utama", ajaxServers[0].label)
        assertEquals("$baseUrl/embed/srv2", ajaxServers[1].url)
        assertEquals("Server Cadangan", ajaxServers[1].label)
    }

    @Test
    fun pipeline_reportsFailedHostsInDiagnosticError() {
        val baseUrl = server.url("/").toString().trimEnd('/')
        server.enqueue(MockResponse().setResponseCode(403).setBody("Cloudflare challenge"))

        val pipeline = StreamExtractorPipeline(client, headers)
        val result = pipeline.extractWithDiagnostics(
            html = """<iframe src="$baseUrl/embed/blocked"></iframe>""",
            pageUrl = "$baseUrl/film/sample",
        )

        assertTrue(result.streams.isEmpty())
        val msg = result.formatDiagnosticError("Rebahin LK21")
        assertTrue("Error message must identify source", msg.contains("Rebahin LK21"))
        assertTrue("Error message must include failed host", msg.contains("localhost"))
    }
}
