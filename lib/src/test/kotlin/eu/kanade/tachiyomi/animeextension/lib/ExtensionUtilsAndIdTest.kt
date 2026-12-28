package eu.kanade.tachiyomi.animeextension.lib

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class ExtensionUtilsAndIdTest {

    @Test
    fun computeSourceId_matchesAniyomiMd5LongAlgorithm() {
        val name = "Rebahin LK21"
        val lang = "id"
        val versionId = 1

        val expectedDigest = MessageDigest.getInstance("MD5")
            .digest("${name.lowercase()}/$lang/$versionId".toByteArray(Charsets.UTF_8))
        var expected = 0L
        for (i in 0..7) {
            expected = expected or ((expectedDigest[i].toLong() and 0xffL) shl (8 * (7 - i)))
        }
        expected = expected and Long.MAX_VALUE

        val actual = ExtensionUtils.computeSourceId(name, lang, versionId)
        assertTrue("Source ID must be non-negative", actual >= 0L)
        assertEquals(expected, actual)
    }

    @Test
    fun normalizeUrl_resolvesRelativeAndProtocolRelativeAndRejectsInvalid() {
        assertEquals(
            "https://cdn.example.com/embed/1",
            ExtensionUtils.normalizeUrl("//cdn.example.com/embed/1", "https://rebahinlk21.lol/film"),
        )
        assertEquals(
            "https://rebahinlk21.lol/watch/123",
            ExtensionUtils.normalizeUrl("/watch/123", "https://rebahinlk21.lol/film"),
        )
        assertNull(ExtensionUtils.normalizeUrl("javascript:void(0)", "https://rebahinlk21.lol/"))
        assertNull(ExtensionUtils.normalizeUrl("about:blank", "https://rebahinlk21.lol/"))
        assertNull(ExtensionUtils.normalizeUrl("data:image/gif;base64,abc", "https://rebahinlk21.lol/"))
    }

    @Test
    fun cleanImageUrl_prefersLazyAttributesAndSkipsPlaceholders() {
        val doc = Jsoup.parse(
            """
            <div>
              <img id="a" src="/images/loader.gif" data-src="//img.example.com/poster.jpg" />
              <img id="b" src="/images/logo.png" />
              <img id="c" srcset="https://img.example.com/hi.jpg 2x, https://img.example.com/lo.jpg 1x" />
            </div>
            """.trimIndent(),
            "https://rebahinlk21.lol",
        )
        assertEquals("https://img.example.com/poster.jpg", ExtensionUtils.cleanImageUrl(doc.selectFirst("#a")))
        assertNull(ExtensionUtils.cleanImageUrl(doc.selectFirst("#b"), "https://rebahinlk21.lol"))
        assertEquals("https://img.example.com/hi.jpg", ExtensionUtils.cleanImageUrl(doc.selectFirst("#c")))
    }

    @Test
    fun isLikelyBlockedEmbed_filtersSocialAndAnalyticsHosts() {
        assertTrue(ExtensionUtils.isLikelyBlockedEmbed("https://www.facebook.com/plugins/like.php"))
        assertTrue(ExtensionUtils.isLikelyBlockedEmbed("https://disqus.com/embed/comments"))
        assertTrue(ExtensionUtils.isLikelyBlockedEmbed("https://www.googletagmanager.com/ns.html"))
        assertFalse(ExtensionUtils.isLikelyBlockedEmbed("https://streamwish.to/e/abc123"))
    }

    @Test
    fun extractEpisodeNumber_parsesCommonFormats() {
        assertEquals(12f, ExtensionUtils.extractEpisodeNumber("Episode 12 Sub Indo", 1f), 0.001f)
        assertEquals(3.5f, ExtensionUtils.extractEpisodeNumber("Ep. 3.5 OVA", 1f), 0.001f)
        assertEquals(7f, ExtensionUtils.extractEpisodeNumber("Full Movie", 7f), 0.001f)
    }
}
