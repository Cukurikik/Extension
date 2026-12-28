package eu.kanade.tachiyomi.animeextension.lib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WpPostsParserTest {

    @Test
    fun parsePostsPage_extractsMediaAndFiltersNonMediaPosts() {
        val json = """
            [
              {
                "link": "https://rebahinlk21.lol/film-aksi-2025/",
                "slug": "film-aksi-2025",
                "title": { "rendered": "Film Aksi &amp; Petualangan (2025)" },
                "excerpt": { "rendered": "<p>Sinopsis film aksi terbaru.</p>" },
                "_embedded": {
                  "wp:featuredmedia": [
                    { "source_url": "https://cdn.example.com/poster-aksi.jpg" }
                  ],
                  "wp:term": [
                    [
                      { "taxonomy": "category", "name": "Action" },
                      { "taxonomy": "category", "name": "Thriller" }
                    ]
                  ]
                }
              },
              {
                "link": "https://rebahinlk21.lol/privacy-policy/",
                "slug": "privacy-policy",
                "title": { "rendered": "Privacy Policy" },
                "excerpt": { "rendered": "<p>Kebijakan privasi.</p>" }
              },
              {
                "link": "https://rebahinlk21.lol/pengumuman-domain/",
                "slug": "pengumuman-domain",
                "title": { "rendered": "Pengumuman Domain Baru" },
                "_embedded": {
                  "wp:term": [
                    [
                      { "taxonomy": "category", "name": "Pengumuman" }
                    ]
                  ]
                }
              }
            ]
        """.trimIndent()

        val page = WpPostsParser.parsePostsPage(json, perPage = 3, filterNonMedia = true)
        assertEquals(1, page.items.size)
        assertTrue("hasNextPage should use raw array length before filtering", page.hasNextPage)

        val item = page.items.first()
        assertEquals("https://rebahinlk21.lol/film-aksi-2025/", item.link)
        assertEquals("Film Aksi & Petualangan (2025)", item.title)
        assertEquals("https://cdn.example.com/poster-aksi.jpg", item.thumbnailUrl)
        assertEquals("Sinopsis film aksi terbaru.", item.excerpt)
        assertEquals(listOf("Action", "Thriller"), item.genres)
    }

    @Test
    fun parsePostsPage_handlesMalformedJsonSafely() {
        val page = WpPostsParser.parsePostsPage("""{"code":"rest_post_invalid_page_number"}""", perPage = 20)
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasNextPage)
    }
}
