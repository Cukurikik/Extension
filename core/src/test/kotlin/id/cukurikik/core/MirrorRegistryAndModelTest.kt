package id.cukurikik.core

import id.cukurikik.core.mirror.MirrorRegistry
import id.cukurikik.core.model.CatalogItem
import id.cukurikik.core.model.CatalogPage
import id.cukurikik.core.model.ExtractionOutcome
import id.cukurikik.core.model.ChallengeSignal
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorRegistryAndModelTest {

    @Test
    fun mirrorRegistry_rotatesHealthyMirrorsAndRespectsQuarantineAndTtl() {
        var nowMs = 1_000L
        val registry = MirrorRegistry(
            cacheTtlMs = 60_000L,
            quarantineDurationMs = 30_000L,
            clock = { nowMs },
        )
        val manifestJson = """
            {
              "version": 1,
              "generated_at": "2026-12-28T03:00:00Z",
              "sources": {
                "muvipro": {
                  "primary": "https://filmlayarkaca21.xyz",
                  "mirrors": ["https://indoxxidlix.global", "https://idlix.casa"],
                  "status": "ok",
                  "http_code": 200,
                  "card_count": 15
                }
              }
            }
        """.trimIndent()
        registry.loadFromJson(manifestJson)
        assertFalse(registry.isCacheStale())
        assertEquals(
            "https://filmlayarkaca21.xyz",
            registry.resolveActiveUrl("muvipro", "https://fallback.example"),
        )

        // Custom override takes highest priority
        assertEquals(
            "https://custom.mirror.example",
            registry.resolveActiveUrl("muvipro", "https://fallback.example", customOverride = "https://custom.mirror.example/"),
        )

        // Quarantining primary promotes first healthy mirror
        registry.markDead("https://filmlayarkaca21.xyz/")
        assertTrue(registry.isQuarantined("https://filmlayarkaca21.xyz"))
        assertEquals(
            "https://indoxxidlix.global",
            registry.resolveActiveUrl("muvipro", "https://fallback.example"),
        )

        // Quarantine expires after TTL
        nowMs += 31_000L
        assertFalse(registry.isQuarantined("https://filmlayarkaca21.xyz"))
        assertEquals(
            "https://filmlayarkaca21.xyz",
            registry.resolveActiveUrl("muvipro", "https://fallback.example"),
        )

        // Manifest cache expires after 60s
        nowMs += 30_000L
        assertTrue(registry.isCacheStale())
    }

    @Test
    fun mirrorRegistry_fetchesRemoteManifestSuccessfully() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"version":1,"generated_at":"2026-12-28T00:00:00Z","sources":{"kebioskop":{"primary":"https://bioskopkeren.top","mirrors":[],"status":"ok"}}}""",
            ),
        )
        server.start()
        try {
            val registry = MirrorRegistry()
            val updated = registry.fetchAndUpdate(server.url("/mirrors.json").toString(), OkHttpClient())
            assertTrue(updated)
            assertEquals("https://bioskopkeren.top", registry.resolveActiveUrl("kebioskop", "https://old.example"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun extractionOutcome_requestsWebViewOnlyWhenStreamsEmptyAndChallengePresent() {
        val page = CatalogPage(listOf(CatalogItem("1", "Test Movie", "/m/1")), hasNextPage = true)
        assertEquals(1, page.items.size)

        val blocked = ExtractionOutcome(
            streams = emptyList(),
            triedHosts = listOf("bysetayico.com"),
            failedHosts = listOf("bysetayico.com"),
            challengeSignals = listOf(
                ChallengeSignal("bysetayico.com", 403, "Need browser session", "https://bysetayico.com/e/abc"),
            ),
        )
        assertTrue(blocked.requiresWebViewFallback)
    }
}
