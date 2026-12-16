package com.omniplayer.network

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UnstableApi
import com.omniplayer.core.media.MediaHttpTimeouts
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.dash.offline.DashDownloader
import androidx.media3.exoplayer.hls.offline.HlsDownloader
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.Downloader
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Media3 offline segment storage and playback for public HLS/DASH streams. */
@UnstableApi
internal object NetworkAdaptiveDownload {
    private val lock = Any()
    private val caches = ConcurrentHashMap<String, SimpleCache>()
    private val helpers = ConcurrentHashMap<String, DownloadHelper>()
    private val downloaders = ConcurrentHashMap<String, Downloader>()
    private var databaseProvider: StandaloneDatabaseProvider? = null

    fun isAdaptiveUrl(url: String): Boolean = when (Uri.parse(url).lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()) {
        "m3u8", "mpd" -> true
        else -> false
    }

    fun mimeType(url: String): String? = when (Uri.parse(url).lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()) {
        "m3u8" -> androidx.media3.common.MimeTypes.APPLICATION_M3U8
        "mpd" -> androidx.media3.common.MimeTypes.APPLICATION_MPD
        else -> null
    }

    suspend fun download(
        context: Context,
        task: NetworkDownloadTask,
        onProgress: (Long, Long, Float) -> Unit
    ) {
        val cacheKey = cacheKey(task.id, task.category)
        val item = mediaItem(task.url)
        val upstream = httpFactory(task.headers)
        val helper = DownloadHelper.forMediaItem(
            context,
            item,
            DefaultRenderersFactory(context),
            DefaultDataSource.Factory(context, upstream)
        )
        helpers[cacheKey] = helper
        val keys = try {
            selectStreamKeys(helper)
        } finally {
            helpers.remove(cacheKey, helper)
            runCatching { helper.release() }
        }
        val cacheFactory = CacheDataSource.Factory()
            .setCache(openCache(context, task.id, task.rootPath, task.category, durableDownload = true))
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(context, upstream))
        val selectedItem = item.buildUpon().setStreamKeys(keys).build()
        val downloader = when (mimeType(task.url)) {
            androidx.media3.common.MimeTypes.APPLICATION_M3U8 -> HlsDownloader(selectedItem, cacheFactory)
            androidx.media3.common.MimeTypes.APPLICATION_MPD -> DashDownloader(selectedItem, cacheFactory)
            else -> error("不支持的流媒体格式")
        }
        downloaders[cacheKey] = downloader
        try {
            downloader.download { total, downloaded, percent -> onProgress(total, downloaded, percent) }
        } finally {
            downloaders.remove(cacheKey, downloader)
        }
    }

    private suspend fun selectStreamKeys(helper: DownloadHelper): List<StreamKey> =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { runCatching { helper.release() } }
            helper.prepare(object : DownloadHelper.Callback {
                override fun onPrepared(helper: DownloadHelper) {
                    if (!continuation.isActive) return
                    runCatching { helper.getDownloadRequest(null).streamKeys }
                        .onSuccess(continuation::resume)
                        .onFailure(continuation::resumeWithException)
                }

                override fun onPrepareError(helper: DownloadHelper, error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            })
        }

    fun cancel(id: String, category: String = "") {
        val key = cacheKey(id, category)
        helpers.remove(key)?.let { runCatching { it.release() } }
        downloaders[key]?.cancel()
    }

    fun openPlaybackFactory(
        context: Context,
        id: String,
        rootPath: String,
        category: String = ""
    ): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(openCache(context, id, rootPath, category, durableDownload = true))
        .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)

    fun openAutoPlaybackFactory(
        context: Context,
        id: String,
        feature: String,
        upstream: androidx.media3.datasource.DataSource.Factory
    ): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(openCache(context, id, "", feature, autoPlayback = true))
        .setUpstreamDataSourceFactory(upstream)

    fun finishAutoPlayback(context: Context, id: String, feature: String, retain: Boolean) {
        val key = cacheKey("auto:$id", feature)
        synchronized(lock) {
            caches.remove(key)?.release()
            activeAutoCaches.remove(key)
            val taskDirectory = File(File(cacheRoot(context, feature), "playback"), id)
            val mediaCache = File(taskDirectory, ".media3-cache")
            if (retain) {
                taskDirectory.mkdirs()
                File(taskDirectory, ".retained").writeText("1")
            } else {
                runCatching { SimpleCache.delete(mediaCache, database(context)) }
                taskDirectory.deleteRecursively()
            }
        }
    }

    fun markAutoPlaybackRetained(context: Context, id: String, feature: String) {
        val directory = File(File(cacheRoot(context, feature), "playback"), id)
        directory.mkdirs()
        File(directory, ".retained").writeText("1")
    }

    fun clearFeatureCache(context: Context, feature: String) {
        checkFeatureCacheCanClear(feature)
        val prefix = "$feature:auto:"
        synchronized(lock) {
            caches.keys.filter { it.startsWith(prefix) }.forEach { key ->
                caches.remove(key)?.let { runCatching { it.release() } }
            }
            cacheRoot(context, feature).deleteRecursively()
        }
    }

    fun checkFeatureCacheCanClear(feature: String) {
        val prefix = "$feature:auto:"
        check(activeAutoCaches.none { it.startsWith(prefix) }) { "请先退出正在播放的视频，再清除该功能缓存" }
    }

    fun cleanupInterruptedAutoPlayback(context: Context, feature: String) {
        val playbackRoot = File(cacheRoot(context, feature), "playback")
        playbackRoot.listFiles().orEmpty().filter { it.isDirectory && !File(it, ".retained").exists() }
            .forEach { it.deleteRecursively() }
    }

    fun cachedBytes(context: Context, id: String, rootPath: String, category: String = ""): Long =
        openCache(context, id, rootPath, category, durableDownload = true).cacheSpace

    fun migrateLegacyDownloadCache(context: Context, id: String, rootPath: String, category: String) {
        cacheDirectory(context, id, rootPath, category, durableDownload = true)
    }

    fun release(id: String, category: String = "") {
        caches.remove(cacheKey(id, category))?.let { runCatching { it.release() } }
    }

    fun delete(context: Context, id: String, rootPath: String, category: String = "") {
        release(id, category)
        val directory = cacheDirectory(context, id, rootPath, category, durableDownload = true)
        SimpleCache.delete(directory, database(context))
        val base = downloadCacheRoot(context, rootPath, category).canonicalFile
        val taskDirectory = runCatching { File(base, id).canonicalFile }.getOrNull() ?: return
        if (taskDirectory.parentFile == base && taskDirectory.exists()) {
            check(taskDirectory.deleteRecursively()) { "无法删除流媒体下载缓存" }
        }
    }

    private fun openCache(
        context: Context,
        id: String,
        rootPath: String,
        category: String,
        durableDownload: Boolean = false,
        autoPlayback: Boolean = false
    ): SimpleCache {
        val cacheId = if (autoPlayback) "auto:$id" else id
        val key = cacheKey(cacheId, category)
        return caches[key] ?: synchronized(lock) {
            caches[key] ?: SimpleCache(
                cacheDirectory(context, id, rootPath, category, durableDownload, autoPlayback),
                NoOpCacheEvictor(),
                database(context)
            ).also {
                caches[key] = it
                if (autoPlayback) activeAutoCaches.add(key)
            }
        }
    }

    private fun cacheKey(id: String, category: String): String =
        "${cacheFeature(category)}:$id"

    private val activeAutoCaches = ConcurrentHashMap.newKeySet<String>()

    private fun cacheDirectory(
        context: Context,
        id: String,
        rootPath: String,
        category: String,
        durableDownload: Boolean = false,
        autoPlayback: Boolean = false
    ): File {
        val base = when {
            autoPlayback -> File(cacheRoot(context, category), "playback").canonicalFile
            durableDownload -> downloadCacheRoot(context, rootPath, category).canonicalFile
            else -> cacheRoot(context, category).canonicalFile
        }
        val taskDirectory = File(base, id).canonicalFile
        require(taskDirectory.parentFile == base) { "下载任务目录无效" }
        if (durableDownload) {
            val legacy = File(cacheRoot(context, category), id)
            if (legacy.isDirectory && !taskDirectory.exists()) {
                runCatching { com.omniplayer.core.SettingsStore.relocateDirectory(legacy, taskDirectory) }
            }
        }
        return File(taskDirectory, ".media3-cache")
    }

    private fun cacheRoot(context: Context, category: String): File =
        com.omniplayer.core.FeatureDownloadDirectories.cachePath(
            context,
            cacheFeature(category)
        )

    private fun downloadCacheRoot(context: Context, rootPath: String, category: String): File {
        val selected = rootPath.takeIf { it.isNotBlank() && !it.startsWith("content://") }
            ?.let(::File)
        if (selected != null) return selected
        val configured = com.omniplayer.core.FeatureDownloadDirectories.path(context, cacheFeature(category))
        if (!configured.startsWith("content://")) return File(configured)
        val appFiles = context.getExternalFilesDir(null) ?: context.filesDir
        return File(File(appFiles, "Downloads"), cacheFeature(category))
    }

    private fun cacheFeature(category: String): String = if (category == "movie") "movie" else "network"

    private fun database(context: Context): StandaloneDatabaseProvider = synchronized(lock) {
        databaseProvider ?: StandaloneDatabaseProvider(context.applicationContext).also { databaseProvider = it }
    }

    private fun mediaItem(url: String): MediaItem = MediaItem.Builder()
        .setUri(url)
        .apply { mimeType(url)?.let(::setMimeType) }
        .build()

    private fun httpFactory(headers: Map<String, String>): DefaultHttpDataSource.Factory =
        DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(MediaHttpTimeouts.CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(MediaHttpTimeouts.READ_TIMEOUT_MS)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)

}
