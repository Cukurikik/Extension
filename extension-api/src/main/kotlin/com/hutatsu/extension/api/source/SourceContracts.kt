package com.hutatsu.extension.api.source

import com.hutatsu.extension.api.model.AudioSourceItem
import com.hutatsu.extension.api.model.ChapterItem
import com.hutatsu.extension.api.model.EpisodeItem
import com.hutatsu.extension.api.model.MediaDetails
import com.hutatsu.extension.api.model.MediaSummary
import com.hutatsu.extension.api.model.MusicMetadata
import com.hutatsu.extension.api.model.NovelChapterContent
import com.hutatsu.extension.api.model.PageItem
import com.hutatsu.extension.api.model.PagedResult
import com.hutatsu.extension.api.model.SourceEntry
import com.hutatsu.extension.api.model.VideoSourceItem

/** Base identity contract shared by all source categories. */
interface BaseSource {
    val info: SourceEntry
    suspend fun getPopular(page: Int): PagedResult<MediaSummary>
    suspend fun search(query: String, page: Int, filters: Map<String, String> = emptyMap()): PagedResult<MediaSummary>
    suspend fun getDetails(itemId: String, url: String): MediaDetails
}

interface AnimeSource : BaseSource {
    suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem>
    suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem>
}

interface MangaSource : BaseSource {
    suspend fun getChapters(itemId: String, url: String): List<ChapterItem>
    suspend fun getPages(chapterId: String, url: String): List<PageItem>
}

interface NovelSource : BaseSource {
    suspend fun getNovelChapters(itemId: String, url: String): List<ChapterItem>
    suspend fun getChapterContent(chapterId: String, url: String): NovelChapterContent
}

interface MusicSource : BaseSource {
    suspend fun getMusicMetadata(itemId: String, url: String): MusicMetadata
    suspend fun getAudioSources(itemId: String, url: String): List<AudioSourceItem>
}

interface MovieSource : BaseSource {
    suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem>
    suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem>
}

interface DramaSource : BaseSource {
    suspend fun getEpisodes(itemId: String, url: String): List<EpisodeItem>
    suspend fun getVideoSources(episodeId: String, url: String): List<VideoSourceItem>
}
