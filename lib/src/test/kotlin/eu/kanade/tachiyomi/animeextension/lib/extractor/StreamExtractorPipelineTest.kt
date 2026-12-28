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

class StreamExtractorPipelineTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient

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
    fun jsUnpacker_unpacksPackedPlayerScript() {
        val packed = """
            eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c.toString(a)+'\\b','g'),k[c]);return p}('0={1:"2://3.4/5/6.7"};',8,8,'src|file|https|cdn|test|hls|master|m3u8'.split('|'),0,{}))
        """.trimIndent()
        val unpacked = JsUnpacker.detectAndUnpackAll(packed)
        assertEquals(1, unpacked.size)
        assertTrue(unpacked.first().contains("https://cdn.test/hls/master.m3u8"))
    }

    @Test
    fun mediaParser_filtersBlockedIframesAndExtractsBase64Iframe() {
        // Base64 of: <iframe src="https://player.example.com/embed/99"></iframe>
        val b64 = "PGlmcmFtZSBzcmM9Imh0dHBzOi8vcGxheWVyLmV4YW1wbGUuY29tL2VtYmVkLzk5Ij48L2lmcmFtZT4="
        val html = """
            <html><body>
              <iframe src="https://www.facebook.com/plugins/page.php"></iframe>
              <iframe data-src="//embed.example.com/video/1"></iframe>
              <div data-embed='<iframe src="https://alt.example.com/e/2"></iframe>'></div>
              <script>document.write(atob("$b64"));</script>
            </body></html>
        """.trimIndent()

        val candidates = MediaParser.extractIframeCandidates(html, "https://rebahinlk21.lol/movie")
        assertEquals(
            listOf(
                "https://embed.example.com/video/1",
                "https://alt.example.com/e/2",
                "https://player.example.com/embed/99",
            ),
            candidates,
        )
    }

    @Test
    fun pipeline_followsIframeUnpacksJsAndExpandsHlsMasterPlaylist() {
        val baseUrl = server.url("/").toString().trimEnd('/')
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/embed/player1" -> {
                        val packed = """
                            eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c.toString(a)+'\\b','g'),k[c]);return p}('0=[{1:"$baseUrl/hls/2.3"}];',4,4,'sources|file|master|m3u8'.split('|'),0,{}))
                        """.trimIndent()
                        val html = """
                            <html><body>
                              <script>$packed</script>
                              <track kind="subtitles" src="$baseUrl/subs/id.vtt" srclang="id" label="Indonesia" />
                            </body></html>
                        """.trimIndent()
                        MockResponse().setResponseCode(200).setBody(html)
                    }
                    "/hls/master.m3u8" -> {
                        val playlist = """
                            #EXTM3U
                            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480
                            480p/index.m3u8
                            #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1920x1080
                            1080p/index.m3u8
                            #EXT-X-STREAM-INF:BANDWIDTH=1400000,RESOLUTION=1280x720
                            720p/index.m3u8
                        """.trimIndent()
                        MockResponse().setResponseCode(200).setBody(playlist)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val pageHtml = """
            <html><body>
              <iframe src="https://disqus.com/embed/comments"></iframe>
              <iframe src="$baseUrl/embed/player1"></iframe>
            </body></html>
        """.trimIndent()

        val pipeline = StreamExtractorPipeline(client, Headers.headersOf("User-Agent", "TestAgent/1.0"))
        val streams = pipeline.extractFromHtml(pageHtml, "$baseUrl/movie/sample")

        assertEquals(3, streams.size)
        assertEquals("$baseUrl/hls/1080p/index.m3u8", streams[0].url)
        assertTrue(streams[0].quality.contains("1080p"))
        assertEquals("$baseUrl/hls/720p/index.m3u8", streams[1].url)
        assertEquals("$baseUrl/hls/480p/index.m3u8", streams[2].url)
        assertEquals("$baseUrl/embed/player1", streams[0].headers["Referer"])
        assertEquals(1, streams[0].subtitles.size)
        assertEquals("Indonesia", streams[0].subtitles.first().lang)
    }

    @Test
    fun doodExtractor_resolvesPassMd5Endpoint() {
        val origin = server.url("/").toString().trimEnd('/')
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/dood/e/xyz123" -> MockResponse().setResponseCode(200).setBody(
                        """
                        <html><script>
                        $.get('/pass_md5/12345-abc/tok999', function(data){});
                        var url = "?token=tok999&expiry=";
                        </script></html>
                        """.trimIndent(),
                    )
                    "/pass_md5/12345-abc/tok999" -> {
                        val ref = request.getHeader("Referer")
                        if (ref.isNullOrBlank()) MockResponse().setResponseCode(403)
                        else MockResponse().setResponseCode(200).setBody("https://media.example.com/v/")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val extractor = DoodExtractor()
        val streams = extractor.extract(
            url = "$origin/dood/e/xyz123",
            referer = "https://rebahinlk21.lol/movie",
            client = client,
            baseHeaders = Headers.headersOf("User-Agent", "TestAgent/1.0"),
        )

        assertEquals(1, streams.size)
        val stream = streams.first()
        assertTrue(stream.url.startsWith("https://media.example.com/v/"))
        assertTrue(stream.url.contains("?token=tok999&expiry="))
        assertEquals("DoodStream (MP4)", stream.quality)
        assertEquals("$origin/", stream.headers["Referer"])
    }

    @Test
    fun pipeline_unwrapsBase64AndJsonEmbedWrappers() {
        val pipeline = StreamExtractorPipeline(client, Headers.headersOf("User-Agent", "TestAgent/1.0"))
        // Base64 of: https://storage.animekita.org/ro/sample.mp4
        val directB64 = java.util.Base64.getEncoder()
            .encodeToString("https://storage.animekita.org/ro/sample.mp4".toByteArray())
        assertEquals(
            "https://storage.animekita.org/ro/sample.mp4",
            pipeline.unwrapEncodedEmbedUrl("https://nontonanime.id/stream/v2/$directB64"),
        )

        // Base64 of: {"u":"https:\/\/megaplay.buzz\/stream\/s-2\/436737\/sub","e":123}
        val jsonB64 = java.util.Base64.getEncoder()
            .encodeToString("""{"u":"https:\/\/megaplay.buzz\/stream\/s-2\/436737\/sub","e":123}""".toByteArray())
        assertEquals(
            "https://megaplay.buzz/stream/s-2/436737/sub",
            pipeline.unwrapEncodedEmbedUrl("https://9anime.ke/stream/embed/$jsonB64"),
        )
    }
}
