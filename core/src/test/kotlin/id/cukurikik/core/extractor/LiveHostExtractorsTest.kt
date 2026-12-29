package id.cukurikik.core.extractor

import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class LiveHostExtractorsTest {

    private val client = OkHttpClient()
    private val headers = Headers.Builder().add("User-Agent", "TestAgent/1.0").build()

    @Test
    fun morenciusExtractor_extractsLinksJsonAndSubtitles() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                <html><body><script>
                var links={"hls2":"https://cdn.example/hls2/master.m3u8?t=1","hls4":"https://cdn.example/hls4/master.m3u8?t=2"};
                jwplayer("vplayer").setup({tracks:[{file:"https://cdn.example/sub-id.vtt",label:"Indonesian",kind:"captions"}]});
                </script></body></html>
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val extractor = MorenciusExtractor()
            assertTrue(extractor.canHandle("https://morencius.com/embed/abc123"))
            val result = extractor.extract(server.url("/embed/abc123").toString(), "https://rebahinlk21.lol/", client, headers)
            assertEquals(2, result.streams.size)
            assertTrue(result.streams[0].url.contains("/hls4/master.m3u8"))
            assertEquals(1, result.streams[0].subtitles.size)
            assertEquals("Indonesian", result.streams[0].subtitles[0].language)
            assertEquals(null, result.challenge)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun puterinExtractor_performsKeyExchangeAndAesGcmDecryption() {
        val keyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val keyHex = keyBytes.joinToString("") { "%02x".format(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val plainJson = """{"file":"https://edge.example/movie/index.m3u8","type":"hls","tracks":[{"file":"https://edge.example/id.vtt","label":"ID","kind":"captions"}]}"""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val encodedPayload = Base64.getEncoder().encodeToString(iv + ct)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path?.startsWith("/e/") == true -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "px_sess=ok; Path=/")
                        .setBody("""<html><script>window.__PX = {"n":"nonce123","d":"$encodedPayload","v":"34"};</script></html>""")
                    request.path == "/api/pk?n=nonce123" -> {
                        val hasCookie = request.getHeader("Cookie")?.contains("px_sess=ok") == true
                        if (hasCookie) {
                            MockResponse().setResponseCode(200).setBody(keyHex)
                        } else {
                            MockResponse().setResponseCode(403).setBody("missing session cookie")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val extractor = PuterinExtractor()
            assertTrue(extractor.canHandle("https://puterin.biz/e/hZVtC4tSNV"))
            val result = extractor.extract(server.url("/e/hZVtC4tSNV").toString(), "https://bioskopkeren.top/", client, headers)
            assertEquals(1, result.streams.size)
            assertEquals("https://edge.example/movie/index.m3u8", result.streams[0].url)
            assertEquals(1, result.streams[0].subtitles.size)
            assertEquals("ID", result.streams[0].subtitles[0].language)
            assertEquals(null, result.challenge)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun byseSpaExtractor_decryptsEnvelopeAndSignalsWebViewOn403() {
        val keyPart1 = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val keyPart2 = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val plain = """{"sources":[{"url":"https://byse-cdn.example/master.m3u8","quality":"1080p"}]}"""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyPart1 + keyPart2, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))

        val b64 = Base64.getUrlEncoder().withoutPadding()
        val envelopeJson = """
            {
              "playback": {
                "iv": "${b64.encodeToString(iv)}",
                "payload": "${b64.encodeToString(ct)}",
                "key_parts": ["${b64.encodeToString(keyPart1)}", "${b64.encodeToString(keyPart2)}"]
              }
            }
        """.trimIndent()

        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody(envelopeJson))
        server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
        server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
        server.start()
        try {
            val extractor = ByseSpaExtractor()
            assertTrue(extractor.canHandle("https://bysetayico.com/e/az3ems0oxv7i/slug"))

            val ok = extractor.extract(server.url("/e/az3ems0oxv7i/slug").toString(), "https://filmlayarkaca21.xyz/", client, headers)
            assertEquals(1, ok.streams.size)
            assertEquals("https://byse-cdn.example/master.m3u8", ok.streams[0].url)

            val blocked = extractor.extract(server.url("/e/blocked12345/slug").toString(), "https://filmlayarkaca21.xyz/", client, headers)
            assertTrue(blocked.streams.isEmpty())
            assertNotNull(blocked.challenge)
            assertTrue(blocked.challenge!!.requiresWebView)
            assertFalse(blocked.challenge!!.reason.isBlank())
        } finally {
            server.shutdown()
        }
    }
}
