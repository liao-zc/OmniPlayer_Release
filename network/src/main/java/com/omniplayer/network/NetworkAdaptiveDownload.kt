package com.omniplayer.network

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UnstableApi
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
        val item = mediaItem(task.url)
        val upstream = httpFactory(task.headers)
        val helper = DownloadHelper.forMediaItem(
            context,
            item,
            DefaultRenderersFactory(context),
            DefaultDataSource.Factory(context, upstream)
        )
        helpers[task.id] = helper
        val keys = try {
            selectStreamKeys(helper)
        } finally {
            helpers.remove(task.id, helper)
            runCatching { helper.release() }
        }
        val cacheFactory = CacheDataSource.Factory()
            .setCache(openCache(context, task.id, task.rootPath))
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(context, upstream))
        val selectedItem = item.buildUpon().setStreamKeys(keys).build()
        val downloader = when (mimeType(task.url)) {
            androidx.media3.common.MimeTypes.APPLICATION_M3U8 -> HlsDownloader(selectedItem, cacheFactory)
            androidx.media3.common.MimeTypes.APPLICATION_MPD -> DashDownloader(selectedItem, cacheFactory)
            else -> error("不支持的流媒体格式")
        }
        downloaders[task.id] = downloader
        try {
            downloader.download { total, downloaded, percent -> onProgress(total, downloaded, percent) }
        } finally {
            downloaders.remove(task.id, downloader)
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

    fun cancel(id: String) {
        helpers.remove(id)?.let { runCatching { it.release() } }
        downloaders[id]?.cancel()
    }

    fun openPlaybackFactory(
        context: Context,
        id: String,
        rootPath: String
    ): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(openCache(context, id, rootPath))
        .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)

    fun cachedBytes(context: Context, id: String, rootPath: String): Long =
        openCache(context, id, rootPath).cacheSpace

    fun release(id: String) {
        caches.remove(id)?.let { runCatching { it.release() } }
    }

    fun delete(context: Context, id: String, rootPath: String) {
        release(id)
        val directory = cacheDirectory(context, id, rootPath)
        SimpleCache.delete(directory, database(context))
        val base = if (rootPath.startsWith("content://")) {
            File(context.noBackupFilesDir, "network-stream-downloads").canonicalFile
        } else {
            runCatching { File(rootPath).canonicalFile }.getOrNull() ?: return
        }
        val taskDirectory = runCatching { File(base, id).canonicalFile }.getOrNull() ?: return
        if (taskDirectory.parentFile == base && taskDirectory.exists()) {
            check(taskDirectory.deleteRecursively()) { "无法删除流媒体下载缓存" }
        }
    }

    private fun openCache(context: Context, id: String, rootPath: String): SimpleCache =
        caches[id] ?: synchronized(lock) {
            caches[id] ?: SimpleCache(
                cacheDirectory(context, id, rootPath),
                NoOpCacheEvictor(),
                database(context)
            ).also { caches[id] = it }
        }

    private fun cacheDirectory(context: Context, id: String, rootPath: String): File {
        val base = if (rootPath.startsWith("content://")) {
            File(context.noBackupFilesDir, "network-stream-downloads").canonicalFile
        } else {
            File(rootPath).canonicalFile
        }
        val taskDirectory = File(base, id).canonicalFile
        require(taskDirectory.parentFile == base) { "下载任务目录无效" }
        return File(taskDirectory, ".media3-cache")
    }

    private fun database(context: Context): StandaloneDatabaseProvider = synchronized(lock) {
        databaseProvider ?: StandaloneDatabaseProvider(context.applicationContext).also { databaseProvider = it }
    }

    private fun mediaItem(url: String): MediaItem = MediaItem.Builder()
        .setUri(url)
        .apply { mimeType(url)?.let(::setMimeType) }
        .build()

    private fun httpFactory(headers: Map<String, String>): DefaultHttpDataSource.Factory =
        DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)

}
