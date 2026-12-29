package id.cukurikik.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import id.cukurikik.core.model.StreamSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

enum class OfflineDownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    REMOVING,
    UNKNOWN,
}

data class DownloadTaskState(
    val id: String,
    val title: String,
    val sourceUrl: String,
    val status: OfflineDownloadStatus,
    val percentDownloaded: Float = 0f,
    val bytesDownloaded: Long = 0L,
    val failureReason: Int = 0,
)

@OptIn(UnstableApi::class)
fun mapMedia3DownloadState(state: Int): OfflineDownloadStatus = when (state) {
    Download.STATE_QUEUED, Download.STATE_RESTARTING -> OfflineDownloadStatus.QUEUED
    Download.STATE_DOWNLOADING -> OfflineDownloadStatus.DOWNLOADING
    Download.STATE_STOPPED -> OfflineDownloadStatus.PAUSED
    Download.STATE_COMPLETED -> OfflineDownloadStatus.COMPLETED
    Download.STATE_FAILED -> OfflineDownloadStatus.FAILED
    Download.STATE_REMOVING -> OfflineDownloadStatus.REMOVING
    else -> OfflineDownloadStatus.UNKNOWN
}

/**
 * Wraps Media3 DownloadManager for offline HLS/MP4 episode caching with per-stream HTTP headers.
 * Stores strictly downloaded media segments (no watch history, favorites, or user accounts).
 */
@OptIn(UnstableApi::class)
class OfflineDownloadController(
    context: Context,
    baseHttpClient: OkHttpClient = OkHttpClient(),
    downloadDir: File = File(context.noBackupFilesDir, "cukurikik_offline_media"),
    maxParallelDownloads: Int = 2,
) {
    private val appContext = context.applicationContext
    private val databaseProvider = StandaloneDatabaseProvider(appContext)
    val downloadCache: Cache = SimpleCache(downloadDir, NoOpCacheEvictor(), databaseProvider)

    private val requestHeadersByUrl = ConcurrentHashMap<String, Map<String, String>>()
    private val titleById = ConcurrentHashMap<String, String>()

    private val headerAwareClient: OkHttpClient = baseHttpClient.newBuilder()
        .addInterceptor { chain ->
            val request = chain.request()
            val extra = requestHeadersByUrl[request.url.toString()]
                ?: requestHeadersByUrl.entries.firstOrNull { request.url.host.equals(it.key.substringAfter("://").substringBefore("/"), ignoreCase = true) }?.value
            if (extra.isNullOrEmpty()) {
                chain.proceed(request)
            } else {
                val builder = request.newBuilder()
                extra.forEach { (k, v) -> builder.header(k, v) }
                chain.proceed(builder.build())
            }
        }
        .build()

    private val upstreamFactory = OkHttpDataSource.Factory(headerAwareClient)
    private val executor = Executors.newFixedThreadPool(maxParallelDownloads.coerceAtLeast(1))

    val downloadManager: DownloadManager = DownloadManager(
        appContext,
        databaseProvider,
        downloadCache,
        upstreamFactory,
        executor,
    ).apply {
        this.maxParallelDownloads = maxParallelDownloads
    }

    private val _tasks = MutableStateFlow<Map<String, DownloadTaskState>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTaskState>> = _tasks.asStateFlow()

    private val listener = object : DownloadManager.Listener {
        override fun onDownloadChanged(
            downloadManager: DownloadManager,
            download: Download,
            finalException: Exception?,
        ) {
            upsertTask(download)
        }

        override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
            val next = _tasks.value.toMutableMap()
            next.remove(download.request.id)
            _tasks.value = next
        }
    }

    init {
        downloadManager.addListener(listener)
        refreshSnapshot()
    }

    fun enqueue(id: String, title: String, source: StreamSource) {
        titleById[id] = title
        if (source.headers.isNotEmpty()) {
            requestHeadersByUrl[source.url] = source.headers
        }
        val uri = Uri.parse(source.url)
        val mimeType = if (source.url.substringBefore("?").endsWith(".m3u8", ignoreCase = true)) {
            MimeTypes.APPLICATION_M3U8
        } else {
            MimeTypes.VIDEO_MP4
        }
        val request = DownloadRequest.Builder(id, uri)
            .setMimeType(mimeType)
            .setData(title.toByteArray(Charsets.UTF_8))
            .build()
        downloadManager.addDownload(request)
        downloadManager.resumeDownloads()
    }

    fun pause(id: String) {
        downloadManager.setStopReason(id, STOP_REASON_USER_PAUSED)
    }

    fun resume(id: String) {
        downloadManager.setStopReason(id, Download.STOP_REASON_NONE)
        downloadManager.resumeDownloads()
    }

    fun remove(id: String) {
        downloadManager.removeDownload(id)
    }

    /**
     * Returns the original source URI when Media3 reports the download as COMPLETED
     * (so CacheDataSource backed by [downloadCache] plays it 100% offline).
     */
    fun completedSourceUri(id: String): String? {
        val task = _tasks.value[id] ?: return null
        return if (task.status == OfflineDownloadStatus.COMPLETED) task.sourceUrl else null
    }

    fun refreshSnapshot() {
        val updated = LinkedHashMap<String, DownloadTaskState>()
        downloadManager.downloadIndex.getDownloads().use { cursor ->
            while (cursor.moveToNext()) {
                val dl = cursor.download
                updated[dl.request.id] = dl.toTaskState()
            }
        }
        _tasks.value = updated
    }

    fun release() {
        downloadManager.removeListener(listener)
        downloadManager.release()
        downloadCache.release()
        executor.shutdown()
    }

    private fun upsertTask(download: Download) {
        val next = _tasks.value.toMutableMap()
        next[download.request.id] = download.toTaskState()
        _tasks.value = next
    }

    private fun Download.toTaskState(): DownloadTaskState {
        val label = titleById[request.id]
            ?: request.data.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8)
            ?: request.id
        return DownloadTaskState(
            id = request.id,
            title = label,
            sourceUrl = request.uri.toString(),
            status = mapMedia3DownloadState(state),
            percentDownloaded = percentDownloaded.takeIf { it >= 0f } ?: 0f,
            bytesDownloaded = bytesDownloaded,
            failureReason = failureReason,
        )
    }

    companion object {
        const val STOP_REASON_USER_PAUSED = 1
    }
}
