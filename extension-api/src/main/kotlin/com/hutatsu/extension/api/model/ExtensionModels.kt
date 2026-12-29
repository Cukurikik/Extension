package com.hutatsu.extension.api.model

import kotlinx.serialization.Serializable

/**
 * Shared constants for Hutatsu Secondary APK Extensions.
 */
object ExtensionContract {
    const val ACTION_BIND_SERVICE = "com.hutatsu.extension.BIND_SERVICE"
    const val API_VERSION = 1
    const val MIN_SUPPORTED_API_VERSION = 1

    const val META_API_VERSION = "hutatsu.extension.api_version"
    const val META_EXTENSION_ID = "hutatsu.extension.id"
    const val META_CATEGORY = "hutatsu.extension.category"
    const val META_LANGUAGE = "hutatsu.extension.lang"
    const val META_NSFW = "hutatsu.extension.nsfw"
}

@Serializable
enum class ExtensionCategory {
    ANIME,
    MANGA,
    NOVEL,
    MUSIC,
    MOVIE,
    DRAMA,
}

@Serializable
enum class ExtensionCapability {
    POPULAR,
    SEARCH,
    DETAILS,
    CHAPTERS,
    PAGES,
    EPISODES,
    VIDEO_SOURCES,
    MUSIC_METADATA,
    AUDIO_SOURCES,
    NOVEL_CHAPTERS,
    CHAPTER_CONTENT,
}

@Serializable
data class ExtensionInfo(
    val id: String,
    val name: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val apiVersion: Int = ExtensionContract.API_VERSION,
    val category: ExtensionCategory,
    val language: String,
    val description: String = "",
    val developer: String = "",
    val nsfw: Boolean = false,
    val capabilities: Set<ExtensionCapability> = emptySet(),
)

@Serializable
data class SourceEntry(
    val id: String,
    val name: String,
    val baseUrl: String,
    val language: String,
    val category: ExtensionCategory,
    val nsfw: Boolean = false,
)

@Serializable
data class MediaSummary(
    val sourceId: String,
    val id: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
    val subtitle: String? = null,
)

@Serializable
data class PagedResult<T>(
    val items: List<T>,
    val page: Int,
    val hasNextPage: Boolean,
)

@Serializable
data class MediaDetails(
    val sourceId: String,
    val id: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
    val description: String? = null,
    val author: String? = null,
    val artist: String? = null,
    val status: String? = null,
    val genres: List<String> = emptyList(),
)

@Serializable
data class ChapterItem(
    val id: String,
    val title: String,
    val url: String,
    val number: Double? = null,
    val dateUpload: Long? = null,
)

@Serializable
data class PageItem(
    val index: Int,
    val imageUrl: String,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class EpisodeItem(
    val id: String,
    val title: String,
    val url: String,
    val number: Double? = null,
    val thumbnailUrl: String? = null,
    val dateUpload: Long? = null,
)

@Serializable
data class VideoSourceItem(
    val url: String,
    val quality: String,
    val isHls: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<SubtitleItem> = emptyList(),
)

@Serializable
data class SubtitleItem(
    val url: String,
    val language: String,
    val label: String,
)

@Serializable
data class MusicMetadata(
    val id: String,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long? = null,
)

@Serializable
data class AudioSourceItem(
    val url: String,
    val quality: String,
    val mimeType: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class NovelChapterContent(
    val chapterId: String,
    val title: String,
    val htmlContent: String,
)

@Serializable
data class PagedRequest(
    val sourceId: String,
    val page: Int = 1,
)

@Serializable
data class SearchRequest(
    val sourceId: String,
    val query: String,
    val page: Int = 1,
    val filters: Map<String, String> = emptyMap(),
)

@Serializable
data class ItemRequest(
    val sourceId: String,
    val itemId: String,
    val url: String = "",
)

@Serializable
data class ExtensionError(
    val code: String,
    val message: String,
    val retryable: Boolean = false,
)
