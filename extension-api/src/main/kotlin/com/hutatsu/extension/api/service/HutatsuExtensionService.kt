package com.hutatsu.extension.api.service

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Process
import com.hutatsu.extension.api.IHutatsuExtensionCallback
import com.hutatsu.extension.api.IHutatsuExtensionService
import com.hutatsu.extension.api.model.ExtensionInfo
import java.security.MessageDigest
import com.hutatsu.extension.api.model.ItemRequest
import com.hutatsu.extension.api.model.PagedRequest
import com.hutatsu.extension.api.model.SearchRequest
import com.hutatsu.extension.api.source.AnimeSource
import com.hutatsu.extension.api.source.BaseSource
import com.hutatsu.extension.api.source.DramaSource
import com.hutatsu.extension.api.source.MangaSource
import com.hutatsu.extension.api.source.MovieSource
import com.hutatsu.extension.api.source.MusicSource
import com.hutatsu.extension.api.source.NovelSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * Base Bound Service for secondary Hutatsu extension APKs.
 *
 * Handles:
 * - Asynchronous coroutine execution off the Binder thread pool.
 * - Per-request cancellation via [cancelRequest].
 * - JSON serialization decoupled from host classloaders.
 * - Caller authentication hook ([isCallerAllowed]) executed on every call.
 */
abstract class HutatsuExtensionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, Job>()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    protected abstract fun provideExtensionInfo(): ExtensionInfo
    protected abstract fun provideSources(): List<BaseSource>

    /**
     * Optional allowlist of trusted host APK signing certificate SHA-256 digests
     * (lowercase hex without colons). When empty, callers must match this extension APK's
     * signing certificate via [PackageManager.SIGNATURE_MATCH].
     */
    protected open val allowedCallerCertSha256: Set<String> = emptySet()

    /**
     * Override to restrict binding to specific host package signatures/UIDs.
     * Defaults to checking both package identity and signing certificate verification.
     */
    protected open fun isCallerAllowed(callingUid: Int): Boolean {
        if (callingUid == Process.myUid()) return true
        val packages = packageManager.getPackagesForUid(callingUid) ?: return false
        return packages.any { pkg ->
            val isAllowedPkg = pkg == "com.hutatsu.app" || pkg.startsWith("com.hutatsu.app.") || pkg == packageName
            isAllowedPkg && hasAllowedSignature(pkg)
        }
    }

    @Suppress("DEPRECATION")
    private fun hasAllowedSignature(pkg: String): Boolean {
        if (pkg == packageName) return true
        if (packageManager.checkSignatures(packageName, pkg) == PackageManager.SIGNATURE_MATCH) {
            return true
        }
        val allowlist = allowedCallerCertSha256
        if (allowlist.isEmpty()) return false
        val normalizedAllowlist = allowlist.map { it.replace(":", "").lowercase() }.toSet()
        return try {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo ?: return false
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
            } else {
                val info = packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                info.signatures ?: return false
            }
            val digest = MessageDigest.getInstance("SHA-256")
            signatures.any { sig ->
                val hex = digest.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
                hex in normalizedAllowlist
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun requireAuthorizedCaller(): Boolean {
        return isCallerAllowed(Binder.getCallingUid())
    }

    private fun findSource(sourceId: String): BaseSource? =
        provideSources().firstOrNull { it.info.id == sourceId }

    private inline fun <reified T> dispatch(
        requestId: String,
        callback: IHutatsuExtensionCallback?,
        crossinline block: suspend () -> T,
    ) {
        if (callback == null) return
        if (!requireAuthorizedCaller()) {
            try {
                callback.onError(requestId, "UNAUTHORIZED_CALLER", "Calling package is not authorized")
            } catch (_: Throwable) {
            }
            return
        }
        inFlight.remove(requestId)?.cancel()
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val result = block()
                val encoded = json.encodeToString(result)
                callback.onSuccess(requestId, encoded)
            } catch (_: CancellationException) {
                try {
                    callback.onError(requestId, "CANCELLED", "Request cancelled")
                } catch (_: Throwable) {
                }
            } catch (t: Throwable) {
                try {
                    callback.onError(
                        requestId,
                        t::class.simpleName ?: "EXTENSION_ERROR",
                        t.message ?: "Unknown extension error",
                    )
                } catch (_: Throwable) {
                }
            } finally {
                inFlight.remove(requestId)
            }
        }
        inFlight[requestId] = job
        job.start()
    }

    private val binder = object : IHutatsuExtensionService.Stub() {
        override fun getExtensionInfo(requestId: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) { provideExtensionInfo() }
        }

        override fun getSources(requestId: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) { provideSources().map { it.info } }
        }

        override fun getPopular(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<PagedRequest>(requestJson)
                val source = findSource(req.sourceId) ?: error("Source not found: ${req.sourceId}")
                source.getPopular(req.page)
            }
        }

        override fun search(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<SearchRequest>(requestJson)
                val source = findSource(req.sourceId) ?: error("Source not found: ${req.sourceId}")
                source.search(req.query, req.page, req.filters)
            }
        }

        override fun getDetails(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<ItemRequest>(requestJson)
                val source = findSource(req.sourceId) ?: error("Source not found: ${req.sourceId}")
                source.getDetails(req.itemId, req.url)
            }
        }

        override fun getChapters(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<ItemRequest>(requestJson)
                val source = findSource(req.sourceId) as? MangaSource
                    ?: error("Source does not implement MangaSource: ${req.sourceId}")
                source.getChapters(req.itemId, req.url)
            }
        }

        override fun getPages(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<ItemRequest>(requestJson)
                val source = findSource(req.sourceId) as? MangaSource
                    ?: error("Source does not implement MangaSource: ${req.sourceId}")
                source.getPages(req.itemId, req.url)
            }
        }

        override fun getEpisodes(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<ItemRequest>(requestJson)
                when (val source = findSource(req.sourceId)) {
                    is AnimeSource -> source.getEpisodes(req.itemId, req.url)
                    is MovieSource -> source.getEpisodes(req.itemId, req.url)
                    is DramaSource -> source.getEpisodes(req.itemId, req.url)
                    else -> error("Source does not support episodes: ${req.sourceId}")
                }
            }
        }

        override fun getVideoSources(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<ItemRequest>(requestJson)
                when (val source = findSource(req.sourceId)) {
                    is AnimeSource -> source.getVideoSources(req.itemId, req.url)
                    is MovieSource -> source.getVideoSources(req.itemId, req.url)
                    is DramaSource -> source.getVideoSources(req.itemId, req.url)
                    else -> error("Source does not support video sources: ${req.sourceId}")
                }
            }
        }

        override fun getMusicMetadata(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<ItemRequest>(requestJson)
                val source = findSource(req.sourceId) as? MusicSource
                    ?: error("Source does not implement MusicSource: ${req.sourceId}")
                source.getMusicMetadata(req.itemId, req.url)
            }
        }

        override fun getAudioSources(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<ItemRequest>(requestJson)
                val source = findSource(req.sourceId) as? MusicSource
                    ?: error("Source does not implement MusicSource: ${req.sourceId}")
                source.getAudioSources(req.itemId, req.url)
            }
        }

        override fun getNovelChapters(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<ItemRequest>(requestJson)
                val source = findSource(req.sourceId) as? NovelSource
                    ?: error("Source does not implement NovelSource: ${req.sourceId}")
                source.getNovelChapters(req.itemId, req.url)
            }
        }

        override fun getChapterContent(requestId: String, requestJson: String, callback: IHutatsuExtensionCallback?) {
            dispatch(requestId, callback) {
                val req = json.decodeFromString<ItemRequest>(requestJson)
                val source = findSource(req.sourceId) as? NovelSource
                    ?: error("Source does not implement NovelSource: ${req.sourceId}")
                source.getChapterContent(req.itemId, req.url)
            }
        }

        override fun cancelRequest(requestId: String) {
            if (!requireAuthorizedCaller()) return
            inFlight.remove(requestId)?.cancel()
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        scope.cancel()
        super.onDestroy()
    }
}
