package id.cukurikik.media

import id.cukurikik.core.model.StreamSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class QueueEntry(
    val id: String,
    val title: String,
    val episodeName: String,
    val primarySource: StreamSource,
    val fallbackSources: List<StreamSource> = emptyList(),
)

data class PlaybackQueueState(
    val items: List<QueueEntry> = emptyList(),
    val currentIndex: Int = -1,
) {
    val currentEntry: QueueEntry?
        get() = items.getOrNull(currentIndex)

    val hasNext: Boolean
        get() = currentIndex in 0 until items.lastIndex

    val hasPrevious: Boolean
        get() = currentIndex > 0
}

/**
 * In-memory playback queue (no watch history or database) that prefers offline completed downloads
 * when a local URI resolver is provided.
 */
class PlaybackQueueController(
    private val localUriResolver: (QueueEntry) -> String? = { null },
) {
    private val _state = MutableStateFlow(PlaybackQueueState())
    val state: StateFlow<PlaybackQueueState> = _state.asStateFlow()

    @Synchronized
    fun setQueue(entries: List<QueueEntry>, startIndex: Int = 0): QueueEntry? {
        val safeIndex = if (entries.isEmpty()) -1 else startIndex.coerceIn(0, entries.lastIndex)
        _state.value = PlaybackQueueState(items = entries.toList(), currentIndex = safeIndex)
        return _state.value.currentEntry
    }

    @Synchronized
    fun enqueue(entry: QueueEntry) {
        val cur = _state.value
        val updated = cur.items + entry
        val nextIndex = if (cur.currentIndex < 0) 0 else cur.currentIndex
        _state.value = PlaybackQueueState(items = updated, currentIndex = nextIndex)
    }

    @Synchronized
    fun removeAt(index: Int): QueueEntry? {
        val cur = _state.value
        if (index !in cur.items.indices) return cur.currentEntry
        val updated = cur.items.toMutableList().apply { removeAt(index) }
        val nextIndex = when {
            updated.isEmpty() -> -1
            index < cur.currentIndex -> cur.currentIndex - 1
            index == cur.currentIndex -> cur.currentIndex.coerceAtMost(updated.lastIndex)
            else -> cur.currentIndex
        }
        _state.value = PlaybackQueueState(items = updated, currentIndex = nextIndex)
        return _state.value.currentEntry
    }

    @Synchronized
    fun next(): QueueEntry? {
        val cur = _state.value
        if (!cur.hasNext) return null
        _state.value = cur.copy(currentIndex = cur.currentIndex + 1)
        return _state.value.currentEntry
    }

    @Synchronized
    fun previous(): QueueEntry? {
        val cur = _state.value
        if (!cur.hasPrevious) return null
        _state.value = cur.copy(currentIndex = cur.currentIndex - 1)
        return _state.value.currentEntry
    }

    @Synchronized
    fun jumpTo(index: Int): QueueEntry? {
        val cur = _state.value
        if (index !in cur.items.indices) return null
        _state.value = cur.copy(currentIndex = index)
        return _state.value.currentEntry
    }

    @Synchronized
    fun clear() {
        _state.value = PlaybackQueueState()
    }

    /**
     * Returns the stream to play for [entry], preferring a completed offline URI if present.
     */
    fun resolvePlaybackSource(entry: QueueEntry): StreamSource {
        val offlineUri = localUriResolver(entry)?.takeIf { it.isNotBlank() }
        return if (offlineUri != null) {
            entry.primarySource.copy(
                url = offlineUri,
                quality = "${entry.primarySource.quality} (Offline)",
                isOffline = true,
            )
        } else {
            entry.primarySource
        }
    }

    fun activePlaybackSource(): StreamSource? = _state.value.currentEntry?.let(::resolvePlaybackSource)
}
