package id.cukurikik.media

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import id.cukurikik.core.model.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaRuntimeControllersTest {

    private fun sampleEntry(id: String, url: String = "https://cdn.example/$id/master.m3u8") =
        QueueEntry(
            id = id,
            title = "Show $id",
            episodeName = "Episode $id",
            primarySource = StreamSource(url = url, quality = "1080p"),
        )

    @Test
    fun playbackQueue_prefersOfflineUriAndNavigatesBounds() {
        val offlineMap = mapOf("ep1" to "https://cdn.example/ep1/offline.m3u8")
        val queue = PlaybackQueueController(localUriResolver = { offlineMap[it.id] })

        assertNull(queue.activePlaybackSource())
        queue.setQueue(listOf(sampleEntry("ep1"), sampleEntry("ep2")))

        val first = queue.activePlaybackSource()
        assertTrue(first!!.isOffline)
        assertEquals("https://cdn.example/ep1/offline.m3u8", first.url)

        val second = queue.next()
        assertEquals("ep2", second?.id)
        assertFalse(queue.activePlaybackSource()!!.isOffline)
        assertNull(queue.next())

        assertEquals("ep1", queue.previous()?.id)
        assertNull(queue.previous())

        queue.enqueue(sampleEntry("ep3"))
        assertEquals("ep3", queue.jumpTo(2)?.id)
        queue.removeAt(2)
        assertEquals("ep2", queue.state.value.currentEntry?.id)
    }

    @Test
    @UnstableApi
    fun downloadStatusMapping_andWebViewStreamFilter() {
        assertEquals(OfflineDownloadStatus.QUEUED, mapMedia3DownloadState(Download.STATE_QUEUED))
        assertEquals(OfflineDownloadStatus.DOWNLOADING, mapMedia3DownloadState(Download.STATE_DOWNLOADING))
        assertEquals(OfflineDownloadStatus.PAUSED, mapMedia3DownloadState(Download.STATE_STOPPED))
        assertEquals(OfflineDownloadStatus.COMPLETED, mapMedia3DownloadState(Download.STATE_COMPLETED))
        assertEquals(OfflineDownloadStatus.FAILED, mapMedia3DownloadState(Download.STATE_FAILED))

        assertTrue(WebViewStreamResolver.isCandidateStreamUrl("https://cdn.example/hls/master.m3u8?token=abc"))
        assertTrue(WebViewStreamResolver.isCandidateStreamUrl("https://cdn.example/video/1080.mp4"))
        assertFalse(WebViewStreamResolver.isCandidateStreamUrl("https://cdn.example/ads/preroll.mp4"))
        assertFalse(WebViewStreamResolver.isCandidateStreamUrl("https://cdn.example/trailer_720.m3u8"))
        assertFalse(WebViewStreamResolver.isCandidateStreamUrl("https://cdn.example/page.html"))
    }
}
