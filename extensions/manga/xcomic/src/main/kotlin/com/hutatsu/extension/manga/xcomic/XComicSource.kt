package com.hutatsu.extension.manga.xcomic

import com.hutatsu.extension.api.model.ChapterItem
import com.hutatsu.extension.api.model.ExtensionCategory
import com.hutatsu.extension.api.model.MediaDetails
import com.hutatsu.extension.api.model.MediaSummary
import com.hutatsu.extension.api.model.PageItem
import com.hutatsu.extension.api.model.PagedResult
import com.hutatsu.extension.api.model.SourceEntry
import com.hutatsu.extension.api.source.MangaSource

/**
 * Proof-of-concept MangaSource implementation for the XComic secondary APK.
 *
 * Demonstrates the full Binder IPC contract (popular, search, details,
 * chapters, pages) without requiring the extension APK to bundle a reader UI
 * or be loaded into the host process via DexClassLoader.
 */
class XComicSource : MangaSource {
    override val info = SourceEntry(
        id = "xcomic.en",
        name = "XComic",
        baseUrl = "https://xcomic.example",
        language = "en",
        category = ExtensionCategory.MANGA,
        nsfw = false,
    )

    override suspend fun getPopular(page: Int): PagedResult<MediaSummary> {
        val items = listOf(
            MediaSummary(
                sourceId = info.id,
                id = "poc-series-1",
                title = "XComic PoC Series",
                url = "${info.baseUrl}/series/poc-series-1",
                subtitle = "Page $page",
            ),
        )
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: Map<String, String>,
    ): PagedResult<MediaSummary> {
        val items = if (query.isBlank()) {
            emptyList()
        } else {
            listOf(
                MediaSummary(
                    sourceId = info.id,
                    id = "poc-search-${query.lowercase().replace(' ', '-')}",
                    title = "Result for: $query",
                    url = "${info.baseUrl}/search?q=${query}",
                ),
            )
        }
        return PagedResult(items = items, page = page, hasNextPage = false)
    }

    override suspend fun getDetails(itemId: String, url: String): MediaDetails {
        return MediaDetails(
            sourceId = info.id,
            id = itemId,
            title = "XComic PoC Series",
            url = url.ifBlank { "${info.baseUrl}/series/$itemId" },
            description = "Served over Hutatsu AIDL Binder IPC from an independently installed secondary APK.",
            status = "Ongoing",
            genres = listOf("Action", "Adventure"),
        )
    }

    override suspend fun getChapters(itemId: String, url: String): List<ChapterItem> {
        return listOf(
            ChapterItem(
                id = "$itemId-ch-1",
                title = "Chapter 1",
                url = "${info.baseUrl}/series/$itemId/chapter-1",
                number = 1.0,
            ),
        )
    }

    override suspend fun getPages(chapterId: String, url: String): List<PageItem> {
        return listOf(
            PageItem(
                index = 0,
                imageUrl = "${info.baseUrl}/pages/$chapterId/001.jpg",
            ),
        )
    }
}
