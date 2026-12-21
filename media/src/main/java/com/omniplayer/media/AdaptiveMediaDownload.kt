package com.omniplayer.media

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UnstableApi
import com.omniplayer.core.media.MediaHttpTimeouts
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.dash.offline.DashDownloader
import androidx.media3.exoplayer.hls.offline.HlsDownloader
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.Transformer
import androidx.media3.common.util.Clock
import androidx.media3.datasource.DataSourceBitmapLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Media3 offline segment storage and playback for public HLS/DASH streams. */
@UnstableApi
object AdaptiveMediaDownload {
    data class CachedMediaCoverage(val contentLength: Long, val ranges: List<Pair<Long, Long>>)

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
        task: MediaDownloadRecord,
        onProgress: (Long, Long, Float) -> Unit
    ) {
        val cacheKey = cacheKey(task.id, task.featureId)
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
            .setCache(openCache(context, task.id, task.rootPath, task.featureId, durableDownload = true))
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

    /** Assemble cached HLS segments or export cached DASH media to a local playable file. */
    suspend fun exportMedia(context: Context, task: MediaDownloadRecord): String {
        if (mimeType(task.url) == androidx.media3.common.MimeTypes.APPLICATION_M3U8) {
            return exportCachedHls(context, task)
                ?: error("HLS uses encrypted tracks, separate audio, or an unsupported segment format")
        }
        val output = exportTarget(context, task, "mp4")
        output.file.parentFile?.let { check(it.isDirectory || it.mkdirs()) { "无法创建视频导出目录" } }
        output.file.delete()
        val cacheFactory = CacheDataSource.Factory()
            .setCache(openCache(context, task.id, task.rootPath, task.featureId, durableDownload = true))
            .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
        val mediaSourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, cacheFactory))
        val assetLoaderFactory = DefaultAssetLoaderFactory(
            context,
            DefaultDecoderFactory.Builder(context).build(),
            Clock.DEFAULT,
            mediaSourceFactory,
            DataSourceBitmapLoader(context)
        )
        try {
            withContext(Dispatchers.Main.immediate) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    val transformer = Transformer.Builder(context)
                        .setAssetLoaderFactory(assetLoaderFactory)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(
                                composition: androidx.media3.transformer.Composition,
                                exportResult: androidx.media3.transformer.ExportResult
                            ) {
                                if (continuation.isActive) continuation.resume(Unit)
                            }

                            override fun onError(
                                composition: androidx.media3.transformer.Composition,
                                exportResult: androidx.media3.transformer.ExportResult,
                                exportException: androidx.media3.transformer.ExportException
                            ) {
                                if (continuation.isActive) continuation.resumeWithException(exportException)
                            }
                        })
                        .build()
                    continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { transformer.cancel() } }
                    try {
                        transformer.start(mediaItem(task.url), output.file.absolutePath)
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            }
            check(output.file.isFile && output.file.length() > 0L) { "视频转换没有生成可播放文件" }
            output.commit()
            return output.path
        } catch (error: Exception) {
            output.discard()
            throw error
        }
    }

    private data class ExportTarget(val file: File, val path: String, val commit: () -> Unit, val discard: () -> Unit)

    private suspend fun exportCachedHls(context: Context, task: MediaDownloadRecord): String? {
        val cache = openCache(context, task.id, task.rootPath, task.featureId, durableDownload = true)
        val cacheFactory = CacheDataSource.Factory().setCache(cache)
        val baseUri = java.net.URI(task.url)
        fun cached(uri: String): ByteArray? = runCatching { readCached(cacheFactory.createDataSource(), uri) }.getOrNull()
        val rootPlaylist = cached(task.url)?.toString(Charsets.UTF_8) ?: return null
        val lines = rootPlaylist.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        if (lines.any { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") }) return null
        val mediaPlaylistUrl = if (lines.any { it.startsWith("#EXT-X-STREAM-INF:") }) {
            val variants = mutableListOf<Pair<Long, String>>()
            lines.forEachIndexed { index, line ->
                if (!line.startsWith("#EXT-X-STREAM-INF:")) return@forEachIndexed
                val next = lines.drop(index + 1).firstOrNull { !it.startsWith("#") } ?: return@forEachIndexed
                val bandwidth = Regex("(?:^|,)BANDWIDTH=(\\d+)").find(line.substringAfter(':'))?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                variants += bandwidth to baseUri.resolve(next).toString()
            }
            variants.sortedByDescending { it.first }.firstNotNullOfOrNull { (_, url) -> url.takeIf { cached(it) != null } }
                ?: return null
        } else task.url
        val playlistBytes = cached(mediaPlaylistUrl) ?: return null
        val playlist = playlistBytes.toString(Charsets.UTF_8)
        if (Regex("(?m)^#EXT-X-KEY:.*METHOD=(?!NONE)").containsMatchIn(playlist)) return null
        if (Regex("(?m)^#EXT-X-BYTERANGE:").containsMatchIn(playlist)) return null
        val mediaLines = playlist.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        val initUri = Regex("#EXT-X-MAP:[^\\r\\n]*URI=\"([^\"]+)\"").find(playlist)?.groupValues?.get(1)
            ?.let { java.net.URI(mediaPlaylistUrl).resolve(it).toString() }
        val segmentUris = mediaLines.filterNot { it.startsWith("#") }
            .map { java.net.URI(mediaPlaylistUrl).resolve(it).toString() }
        if (segmentUris.isEmpty()) return null
        val initSegment = if (initUri == null) null else cached(initUri) ?: return null
        val segments = segmentUris.map { cached(it) ?: return null }
        val isTransportStream = segments.all(::isMpegTransportStream)
        val isFragmentedMp4 = initSegment != null && segments.all { it.hasMp4BoxHeader() }
        if ((!isTransportStream && !isFragmentedMp4) || (initSegment != null && !isFragmentedMp4)) return null

        val extension = if (isTransportStream) "ts" else "mp4"
        val output = exportTarget(context, task, extension)
        try {
            output.file.parentFile?.let { check(it.isDirectory || it.mkdirs()) { "Unable to create video export directory" } }
            output.file.outputStream().buffered().use { out ->
                initSegment?.let(out::write)
                segments.forEach(out::write)
            }
            check(output.file.isFile && output.file.length() > 0L) { "Segment assembly produced no playable file" }
            output.commit()
            return output.path
        } catch (error: Exception) {
            output.discard()
            throw error
        }
    }

    private fun readCached(source: DataSource, uri: String): ByteArray {
        var opened = false
        return try {
            source.open(DataSpec(Uri.parse(uri)))
            opened = true
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = source.read(buffer, 0, buffer.size)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } finally {
            if (opened) source.close()
        }
    }

    private fun isMpegTransportStream(bytes: ByteArray): Boolean =
        bytes.size >= 3 * 188 && bytes[0] == 0x47.toByte() && bytes[188] == 0x47.toByte() && bytes[376] == 0x47.toByte()

    private fun ByteArray.hasMp4BoxHeader(): Boolean =
        size >= 8 && (get(4) == 'm'.code.toByte() || get(4) == 'f'.code.toByte() || get(4) == 's'.code.toByte())

    private fun exportTarget(context: Context, task: MediaDownloadRecord, extension: String): ExportTarget {
        val safeName = task.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(90).ifBlank { "video" } + ".$extension"
        val rootPath = task.rootPath
        if (rootPath.startsWith("content://")) {
            val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, Uri.parse(rootPath))
                ?: error("下载目录不可用")
            val directory = root.findFile(task.id)?.takeIf { it.isDirectory } ?: root.createDirectory(task.id)
                ?: error("无法创建下载任务目录")
            val mime = if (extension == "ts") "video/mp2t" else "video/mp4"
            val document = directory.findFile(safeName)?.takeIf { it.isFile } ?: directory.createFile(mime, safeName)
                ?: error("无法创建 MP4 文件")
            val temp = File(File(context.cacheDir, "adaptive-export"), "${task.id}.$extension")
            return ExportTarget(temp, document.uri.toString(), {
                context.contentResolver.openOutputStream(document.uri, "wt").use { destination ->
                    checkNotNull(destination) { "无法写入下载目录" }
                    temp.inputStream().use { it.copyTo(destination) }
                }
                temp.delete()
            }, { temp.delete(); document.delete() })
        }
        val base = rootPath.takeIf(String::isNotBlank)?.let(::File)
            ?: File(com.omniplayer.core.FeatureDownloadDirectories.path(context, cacheFeature(task.featureId)))
        val directory = File(base, task.id)
        val file = File(directory, safeName)
        return ExportTarget(file, file.absolutePath, {}, { file.delete() })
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

    /** Cached byte intervals for one media URL, used to mark saved content on the seek bar. */
    fun cachedMediaCoverage(
        context: Context,
        id: String,
        rootPath: String,
        category: String,
        mediaUrl: String,
        autoPlayback: Boolean
    ): CachedMediaCoverage = runCatching {
        val cache = openCache(context, id, rootPath, category, durableDownload = !autoPlayback, autoPlayback = autoPlayback)
        val metadata = cache.getContentMetadata(mediaUrl)
        val contentLength = ContentMetadata.getContentLength(metadata)
        val ranges = cache.getCachedSpans(mediaUrl)
            .filter { it.isCached }
            .map { it.position to (it.position + it.length) }
            .sortedBy { it.first }
        CachedMediaCoverage(contentLength, ranges)
    }.getOrDefault(CachedMediaCoverage(-1L, emptyList()))

    /** Total bytes cached for every URL belonging to this media item. */
    fun cachedByteCount(
        context: Context,
        id: String,
        rootPath: String,
        category: String,
        autoPlayback: Boolean
    ): Long = runCatching {
        openCache(context, id, rootPath, category, durableDownload = !autoPlayback, autoPlayback = autoPlayback).cacheSpace
    }.getOrDefault(0L)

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
        val cacheName = if (durableDownload) "media3-cache" else ".media3-cache"
        val cache = File(taskDirectory, cacheName)
        if (durableDownload) {
            val hiddenCache = File(taskDirectory, ".media3-cache")
            if (hiddenCache.isDirectory && !cache.exists() && !hiddenCache.renameTo(cache)) {
                return hiddenCache
            }
        }
        return cache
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

    private fun cacheFeature(featureId: String): String = featureId.ifBlank { "network" }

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
