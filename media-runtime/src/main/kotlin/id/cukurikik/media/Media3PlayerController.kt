package id.cukurikik.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import id.cukurikik.core.model.StreamSource
import okhttp3.OkHttpClient

/**
 * Reusable Media3 ExoPlayer controller with per-stream HTTP header injection, subtitle tracks,
 * optional offline CacheDataSource integration, and automatic queue advance.
 */
@OptIn(UnstableApi::class)
class Media3PlayerController(
    context: Context,
    private val queueController: PlaybackQueueController,
    baseHttpClient: OkHttpClient = OkHttpClient(),
    private val offlineCache: Cache? = null,
    private val onStreamError: ((QueueEntry?, PlaybackException) -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    @Volatile
    private var activeHeaders: Map<String, String> = emptyMap()

    private val headerClient: OkHttpClient = baseHttpClient.newBuilder()
        .addInterceptor { chain ->
            val snapshot = activeHeaders
            if (snapshot.isEmpty()) {
                chain.proceed(chain.request())
            } else {
                val builder = chain.request().newBuilder()
                snapshot.forEach { (k, v) -> builder.header(k, v) }
                chain.proceed(builder.build())
            }
        }
        .build()

    private val httpFactory = OkHttpDataSource.Factory(headerClient)

    private val dataSourceFactory = if (offlineCache != null) {
        CacheDataSource.Factory()
            .setCache(offlineCache)
            .setUpstreamDataSourceFactory(httpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    } else {
        httpFactory
    }

    val player: ExoPlayer = ExoPlayer.Builder(appContext)
        .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
        .build()

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                val nextEntry = queueController.next() ?: return
                prepareEntry(nextEntry, autoPlay = true)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            onStreamError?.invoke(queueController.state.value.currentEntry, error)
        }
    }

    init {
        player.addListener(listener)
    }

    fun playCurrent(autoPlay: Boolean = true) {
        val entry = queueController.state.value.currentEntry ?: return
        prepareEntry(entry, autoPlay)
    }

    fun prepareEntry(entry: QueueEntry, autoPlay: Boolean = true) {
        val source = queueController.resolvePlaybackSource(entry)
        prepareSource(source, autoPlay)
    }

    fun prepareSource(source: StreamSource, autoPlay: Boolean = true) {
        activeHeaders = source.headers
        val subtitles = source.subtitles.map { track ->
            val subMime = if (track.url.substringBefore("?").endsWith(".srt", ignoreCase = true)) {
                MimeTypes.APPLICATION_SUBRIP
            } else {
                MimeTypes.TEXT_VTT
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.url))
                .setMimeType(subMime)
                .setLanguage(track.language)
                .setLabel(track.language)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
        val mediaItem = MediaItem.Builder()
            .setUri(source.url)
            .setSubtitleConfigurations(subtitles)
            .build()
        player.setMediaItem(mediaItem)
        player.prepare()
        player.playWhenReady = autoPlay
    }

    fun skipNext(): Boolean {
        val next = queueController.next() ?: return false
        prepareEntry(next, autoPlay = true)
        return true
    }

    fun skipPrevious(): Boolean {
        val prev = queueController.previous() ?: return false
        prepareEntry(prev, autoPlay = true)
        return true
    }

    fun release() {
        player.removeListener(listener)
        player.release()
    }
}
