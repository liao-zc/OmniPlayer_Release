package com.omniplayer.media

import com.omniplayer.core.media.DownloadRateEstimator
import com.omniplayer.core.media.MediaHttpTimeouts
import com.omniplayer.core.media.MediaTransferRetry
import com.omniplayer.core.media.MediaNetworkDiagnostics
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.core.SettingsStore

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class MediaDownloadRecord(
    val id: String,
    val title: String,
    val url: String,
    val path: String,
    val siteName: String,
    val createdAt: Long,
    val bytes: Long = 0,
    val total: Long = 0,
    val speed: Long = 0,
    val status: String = "queued",
    val rootPath: String = "",
    val headers: Map<String, String> = emptyMap(),
    val refreshContext: MediaDownloadRefreshContext? = null,
    val refreshAttemptCount: Int = 0,
    val category: String = "",
    val featureId: String = "",
    val speedSampleAtElapsedMs: Long = 0L
) {
    val progress: Int get() = if (total > 0) ((bytes * 100L) / total).toInt().coerceIn(0, 100) else 0
}

data class MediaDownloadRefreshContext(
    val siteId: String,
    val episodeId: String,
    val episodeTitle: String,
    val episodePageUrl: String,
    val seriesTitle: String
)

data class MediaDownloadRequest(
    val title: String,
    val url: String,
    val siteName: String,
    val rootPath: String,
    val featureId: String,
    val category: String = "",
    val headers: Map<String, String> = emptyMap(),
    val refreshContext: MediaDownloadRefreshContext? = null
)

fun interface MediaDownloadAddressRefresher {
    suspend fun refresh(context: Context, task: MediaDownloadRecord): MediaDownloadRecord?
}

object MediaDownloadAddressRefreshRegistry {
    @Volatile private var refresher: MediaDownloadAddressRefresher? = null
    fun register(value: MediaDownloadAddressRefresher) { refresher = value }
    suspend fun refresh(context: Context, task: MediaDownloadRecord): MediaDownloadRecord? =
        refresher?.refresh(context, task)
}

/** Resumable public-media downloader for direct files and selected HLS/DASH streams. */
@UnstableApi
object MediaDownloads {
    private const val PREFS = "media-downloads"
    private const val KEY = "tasks"
    private const val TRASH_KEY = "deleted-completed-tasks"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val paused = ConcurrentHashMap.newKeySet<String>()
    private val resumeAfterPause = ConcurrentHashMap.newKeySet<String>()
    private val connections = ConcurrentHashMap<String, HttpURLConnection>()
    private val recordsLock = Any()
    // One shared queue prevents each media feature from oversubscribing the device independently.
    private val transferSlots = Semaphore(MAX_SUPPORTED_CONCURRENT_TRANSFERS)
    private val activeTransfers = AtomicInteger()

    fun activeJobCount(): Int = jobs.values.count(Job::isActive)

    private fun ensureService(context: Context) {
        val service = android.content.Intent(context, MediaDownloadService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service)
    }

    fun list(context: Context): List<MediaDownloadRecord> {
        return readRows(context, KEY)
    }

    fun trash(context: Context): List<MediaDownloadRecord> {
        return readRows(context, TRASH_KEY)
    }

    fun importLegacyStore(
        context: Context,
        legacyPreferencesName: String,
        featureId: String,
        category: String? = null
    ) {
        require(featureId.isNotBlank())
        val current = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val migrationKey = "legacy-store-migrated-$featureId${category?.let { "-category-$it" }.orEmpty()}"
        if (current.getBoolean(migrationKey, false)) return
        val legacy = context.getSharedPreferences(legacyPreferencesName, Context.MODE_PRIVATE)
        val edit = current.edit()
        listOf(KEY, TRASH_KEY).forEach { key ->
            val rows = runCatching { JSONArray(current.getString(key, "[]")) }.getOrDefault(JSONArray())
            val knownIds = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("id") }.toMutableSet()
            val imported = runCatching { JSONArray(legacy.getString(key, "[]")) }.getOrNull() ?: return@forEach
            for (index in 0 until imported.length()) {
                val row = imported.optJSONObject(index) ?: continue
                if (category != null && row.optString("category") != category) continue
                if (row.optString("featureId").isBlank() || category != null) row.put("featureId", featureId)
                val id = row.optString("id")
                if (id.isBlank()) continue
                if (knownIds.add(id)) {
                    rows.put(row)
                } else if (category != null) {
                    for (currentIndex in 0 until rows.length()) {
                        val existing = rows.optJSONObject(currentIndex) ?: continue
                        if (existing.optString("id") == id && existing.optString("featureId") != featureId) {
                            existing.put("featureId", featureId)
                            break
                        }
                    }
                }
            }
            if (rows.length() > 0 || current.contains(key)) edit.putString(key, rows.toString())
        }
        edit.putBoolean(migrationKey, true).commit()
    }

    fun migrateLegacyAdaptiveDownloads(context: Context, featureId: String? = null) {
        (list(context) + trash(context)).filter { (featureId == null || it.featureId == featureId) && it.path.startsWith("media-cache://") }.forEach { task ->
            AdaptiveMediaDownload.migrateLegacyDownloadCache(context, task.id, task.rootPath, task.featureId)
        }
    }

    fun cleanupInterruptedPlaybackCaches(context: Context) {
        FeatureDownloadDirectories.featureIds.forEach { AdaptiveMediaDownload.cleanupInterruptedAutoPlayback(context, it) }
    }

    /** Resume interrupted public media downloads for a selected feature. */
    fun resumePending(context: Context, category: String? = null, featureId: String? = null) {
        list(context).filter { (category == null || it.category == category) && (featureId == null || it.featureId == featureId) }.forEach { task ->
            when {
                task.status == "deleting" -> delete(context, task.id, removeFile = true)
                task.status == "downloading" || task.status == "queued" || task.status == "converting" || task.status.startsWith("failed:") -> resume(context, task.id)
            }
        }
    }

    fun restore(context: Context, id: String) {
        val removed = trash(context).firstOrNull { it.id == id } ?: return
        synchronized(recordsLock) {
            saveRows(context, TRASH_KEY, trash(context).filterNot { it.id == id })
            mutateRows(context, KEY) { it + removed.copy(status = if (removed.status == "completed") "completed" else "queued", speed = 0) }
        }
        if (removed.status != "completed") resume(context, id)
    }

    fun emptyTrash(context: Context) {
        trash(context).forEach { purgeTrash(context, it.id) }
    }

    fun purgeTrash(context: Context, id: String) {
        val removed = trash(context).firstOrNull { it.id == id } ?: return
        scope.launch {
            runCatching { deleteTarget(context.applicationContext, removed) }
                .onSuccess { mutateRows(context, TRASH_KEY) { rows -> rows.filterNot { it.id == id } } }
                .onFailure { error ->
                    mutateRows(context, TRASH_KEY) { rows -> rows.map {
                        if (it.id == id) it.copy(status = "delete-failed: ${error.message.orEmpty()}".take(220)) else it
                    } }
                }
        }
    }

    fun enqueue(context: Context, request: MediaDownloadRequest): String {
        val old = list(context).firstOrNull { it.url == request.url && it.category == request.category }
        if (old != null) {
            if (old.status != "completed") resume(context, old.id)
            return old.id
        }
        val adaptive = AdaptiveMediaDownload.isAdaptiveUrl(request.url)
        val ext = request.url.substringBefore('?').substringAfterLast('.', "mp4").take(5).lowercase().let {
            if (it in setOf("mp4", "m4v", "m3u8", "mpd", "webm", "mkv", "mov", "avi", "mpg", "mpeg", "3gp", "ogv", "ts")) it else "mp4"
        }
        val base = request.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(90).ifBlank { "video" }
        val id = UUID.randomUUID().toString()
        val contextPath = request.rootPath.ifBlank { FeatureDownloadDirectories.path(context, request.featureId) }
        val filename = "$base.$ext"
        val safeHeaders = request.headers.filterKeys { it.lowercase() in setOf("user-agent", "referer", "origin", "cookie", "accept", "accept-language", "authorization") }
        val outputPath = if (adaptive) {
            "media-cache://$id"
        } else if (contextPath.startsWith("content://")) {
            val root = DocumentFile.fromTreeUri(context, Uri.parse(contextPath)) ?: error("下载目录不可用")
            val taskFolder = root.createDirectory(id) ?: error("无法创建任务目录")
            (taskFolder.createFile(mimeFor(ext), filename) ?: error("无法在任务目录创建文件")).uri.toString()
        } else {
            val root = File(com.omniplayer.core.SettingsStore.validateRoot(contextPath), id)
            check(root.isDirectory || root.mkdirs()) { "下载目录不可用" }
            File(root, filename).absolutePath
        }
        val row = MediaDownloadRecord(id, request.title, request.url, outputPath, request.siteName, System.currentTimeMillis(), rootPath = contextPath, headers = safeHeaders, refreshContext = request.refreshContext, category = request.category, featureId = request.featureId)
        mutateRows(context, KEY) { it + row }
        resume(context, row.id)
        return row.id
    }

    fun pause(context: Context, id: String) {
        resumeAfterPause -= id
        paused += id
        connections.remove(id)?.disconnect()
        AdaptiveMediaDownload.cancel(id, list(context).firstOrNull { it.id == id }?.featureId.orEmpty())
        jobs[id]?.cancel()
        update(context, id) { it.copy(status = "paused", speed = 0, speedSampleAtElapsedMs = 0L) }
    }

    fun resume(context: Context, id: String): Unit = synchronized(jobs) {
        jobs[id]?.takeIf { !it.isCompleted }?.let { active ->
            if (!idPaused(id)) return
            resumeAfterPause += id
            update(context, id) { it.copy(status = "downloading", speed = 0L, speedSampleAtElapsedMs = 0L) }
            active.invokeOnCompletion {
                scope.launch {
                    if (resumeAfterPause.remove(id) && list(context).firstOrNull { it.id == id }?.status == "downloading" && jobs[id]?.isActive != true) {
                        paused -= id
                        resume(context, id)
                    }
                }
            }
            return
        }
        val task = list(context).firstOrNull { it.id == id } ?: return
        if (task.status == "deleting" || task.status == "completed") return
        val appContext = context.applicationContext
        ensureService(appContext)
        resumeAfterPause -= id
        paused -= id
        val status = if (activeTransfers.get() < SettingsStore.maxDownloads(context)) "downloading" else "queued"
        update(context, id) { it.copy(status = status, speed = 0L, speedSampleAtElapsedMs = 0L) }
        val job = scope.launch(start = CoroutineStart.LAZY) { transferWithRetry(appContext, id) }
        jobs[id] = job
        job.invokeOnCompletion { jobs.remove(id, job) }
        job.start()
        Unit
    }

    fun delete(context: Context, id: String, removeFile: Boolean = true) {
        val row = list(context).firstOrNull { it.id == id } ?: return
        resumeAfterPause -= id
        paused += id
        connections.remove(id)?.disconnect()
        AdaptiveMediaDownload.cancel(id, row.featureId)
        val activeJob = jobs.remove(id)?.also { it.cancel() }
        if (!removeFile) {
            mutateRows(context, TRASH_KEY) { rows -> (rows.filterNot { it.id == id } + row.copy(speed = 0)).takeLast(500) }
            mutateRows(context, KEY) { rows -> rows.filterNot { it.id == id } }
            paused -= id
            return
        }
        mutateRows(context, TRASH_KEY) { rows ->
            (rows.filterNot { it.id == id } + row.copy(status = "正在删除本机文件", speed = 0)).takeLast(500)
        }
        update(context, id) { it.copy(status = "deleting", speed = 0) }
        scope.launch {
            activeJob?.join()
            runCatching { deleteTarget(context.applicationContext, row) }
                .onSuccess {
                    mutateRows(context, KEY) { rows -> rows.filterNot { it.id == id } }
                    mutateRows(context, TRASH_KEY) { rows -> rows.map {
                        if (it.id == id) it.copy(status = "本机文件已删除，可恢复任务") else it
                    } }
                }
                .onFailure { error ->
                    mutateRows(context, TRASH_KEY) { rows -> rows.filterNot { it.id == id } }
                    update(context, id) { it.copy(status = "delete-failed: ${error.message.orEmpty()}".take(220)) }
                }
            paused -= id
        }
    }

    private suspend fun transferWithRetry(context: Context, id: String) {
        var attempts = 0
        while (!idPaused(id)) {
            val task = list(context).firstOrNull { it.id == id && it.status != "deleting" } ?: return
            val kind = "media-download"
            try {
                val addressRefreshed = withConfiguredTransferLimit(context) {
                    if (idPaused(id)) return@withConfiguredTransferLimit false
                    update(context, id) { it.copy(status = "downloading") }
                    transfer(context, task)
                }
                if (!addressRefreshed) return
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (error is CancellationException) throw error
                if (idPaused(id)) return
                val httpFailure = when (error) {
                    is DownloadHttpException -> error
                    is HttpDataSource.InvalidResponseCodeException -> DownloadHttpException(
                        error.responseCode,
                        error.headerFields.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value?.firstOrNull()
                    )
                    else -> null
                }
                val retryDelay = MediaTransferRetry.delayMs(attempts++, httpFailure?.retryAfter)
                if (retryDelay != null && MediaTransferRetry.isTransient(httpFailure ?: error)) {
                    MediaNetworkDiagnostics.logFailure(context, kind, task.url, error, attempts)
                    update(context, id) { it.copy(speed = 0, speedSampleAtElapsedMs = 0L, status = "queued") }
                    delay(retryDelay)
                    continue
                }
                MediaNetworkDiagnostics.logFailure(context, "$kind-terminal", task.url, error, attempts)
                val safeMessage = error.message.orEmpty().replace(Regex("https?://\\S+", RegexOption.IGNORE_CASE), "媒体地址")
                update(context, id) {
                    it.copy(speed = 0, speedSampleAtElapsedMs = 0L, status = "failed: $safeMessage".take(220))
                }
                return
            }
        }
    }

    private suspend fun <T> withConfiguredTransferLimit(context: Context, block: suspend () -> T): T {
        transferSlots.acquire()
        try {
            while (true) {
                val active = activeTransfers.incrementAndGet()
                if (active <= SettingsStore.maxDownloads(context)) break
                activeTransfers.decrementAndGet()
                delay(150L)
            }
            return try { block() } finally { activeTransfers.decrementAndGet() }
        } finally {
            transferSlots.release()
        }
    }

    /** Returns true when the next attempt should use a refreshed media address. */
    private suspend fun transfer(context: Context, original: MediaDownloadRecord): Boolean {
        val isDocument = original.path.startsWith("content://")
        val target = if (isDocument) null else File(original.path)
        val partial = target?.let { File(it.path + ".part") }
        var connection: HttpURLConnection? = null
        val transferStartedAt = android.os.SystemClock.elapsedRealtime()
        val transferKind = "media-download"
        try {
            if (AdaptiveMediaDownload.isAdaptiveUrl(original.url)) {
                MediaNetworkDiagnostics.logStart(context, transferKind, original.url, original.bytes)
                transferAdaptive(context, original)
                return false
            }
            target?.parentFile?.let { check(it.isDirectory || it.mkdirs()) { "无法创建下载目录" } }
            val document = if (isDocument) DocumentFile.fromSingleUri(context, Uri.parse(original.path)) ?: error("下载文件不可用") else null
            val offset = if (document != null) document.length() else partial!!.length()
            MediaNetworkDiagnostics.logStart(
                context,
                transferKind,
                original.url,
                offset
            )
            connection = (URL(original.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = MediaHttpTimeouts.CONNECT_TIMEOUT_MS
                readTimeout = MediaHttpTimeouts.READ_TIMEOUT_MS
                instanceFollowRedirects = true
                val userAgent = original.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
                    ?: "OmniPlayer/Android"
                setRequestProperty("User-Agent", userAgent)
                original.headers.forEach { (name, value) ->
                    if (name.lowercase() != "user-agent") setRequestProperty(name, value)
                }
                setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
            }
            connections[original.id] = connection
            val code = connection.responseCode
            MediaNetworkDiagnostics.logResponse(
                context,
                transferKind,
                original.url,
                code,
                android.os.SystemClock.elapsedRealtime() - transferStartedAt
            )
            if (code == 401 || code == 403 || code == 404) {
                val refreshed = if (original.refreshAttemptCount == 0 && partial != null)
                    refreshDownloadAddress(context, original) else null
                if (refreshed != null) {
                    check(partial?.delete() == true || partial?.exists() != true) { "无法清除旧媒体分片，已停止更换地址" }
                    connections.remove(original.id, connection)
                    connection.disconnect()
                    update(context, original.id) { refreshed }
                    return true
                }
            }
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                throw DownloadHttpException(code, connection.getHeaderField("Retry-After"))
            }
            val append = offset > 0 && code == HttpURLConnection.HTTP_PARTIAL
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                val rangeStart = Regex("^bytes\\s+(\\d+)-", RegexOption.IGNORE_CASE)
                    .find(connection.getHeaderField("Content-Range").orEmpty())?.groupValues?.get(1)?.toLongOrNull()
                check(rangeStart == offset) { "服务器续传范围与本地分片不一致，已拒绝拼接" }
            }
            val start = if (append) offset else 0L
            val rangeTotal = Regex("^bytes\\s+\\d+-\\d+/(\\d+)$", RegexOption.IGNORE_CASE)
                .find(connection.getHeaderField("Content-Range").orEmpty())?.groupValues?.get(1)?.toLongOrNull()
            val contentLength = connection.getHeaderFieldLong("Content-Length", -1L)
            val total = rangeTotal ?: contentLength.takeIf { it >= 0L }?.plus(start) ?: 0L
            var written = start
            val rateEstimator = DownloadRateEstimator()
            var ratePublishedAt = android.os.SystemClock.elapsedRealtime()
            var lastDiagnosticAt = ratePublishedAt
            var lastDiagnosticBytes = written
            rateEstimator.addSample(ratePublishedAt, written)
            connection.inputStream.use { input ->
                val output = when {
                    document != null -> context.contentResolver.openOutputStream(document.uri, if (append) "wa" else "wt") ?: error("无法写入所选文件夹")
                    else -> java.io.FileOutputStream(partial!!, append)
                }
                output.buffered().use { outputStream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (idPaused(original.id)) return false
                        val count = input.read(buffer)
                        if (count < 0) break
                        outputStream.write(buffer, 0, count); written += count
                        val now = android.os.SystemClock.elapsedRealtime()
                        val estimate = rateEstimator.addSample(now, written)
                        if (now - lastDiagnosticAt >= 10_000L) {
                            MediaNetworkDiagnostics.logProgress(context, transferKind, original.url, estimate.bytesPerSecond, written - lastDiagnosticBytes)
                            lastDiagnosticAt = now
                            lastDiagnosticBytes = written
                        }
                        if (now - ratePublishedAt >= 1_000L) {
                            update(context, original.id) {
                                it.copy(
                                    bytes = written,
                                    total = total,
                                    speed = estimate.bytesPerSecond,
                                    speedSampleAtElapsedMs = estimate.lastProgressAtElapsedMs,
                                    status = "downloading"
                                )
                            }
                            ratePublishedAt = now
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            val finalBytes = document?.length() ?: partial!!.length()
            if (finalBytes != written || (total > 0L && written != total) || written == 0L) {
                update(context, original.id) { it.copy(bytes = finalBytes, total = total) }
                throw EOFException("下载内容不完整，已保留接收的数据")
            }
            if (partial != null) {
                check(partial.renameTo(target) ||
                    (partial.copyTo(target, overwrite = true).length() == finalBytes && partial.delete())
                ) { "无法保存下载文件" }
            }
            update(context, original.id) {
                it.copy(bytes = finalBytes, total = total, speed = 0, speedSampleAtElapsedMs = 0L, status = "completed")
            }
            MediaNetworkDiagnostics.logComplete(context, transferKind, original.url, finalBytes, android.os.SystemClock.elapsedRealtime() - transferStartedAt)
            return false
        } catch (error: IOException) {
            if (!idPaused(original.id) && partial?.isFile == true) {
                update(context, original.id) { it.copy(bytes = partial.length()) }
            }
            throw error
        } finally {
            connection?.let {
                connections.remove(original.id, it)
                it.disconnect()
            }
        }
    }

    private class DownloadHttpException(
        override val statusCode: Int,
        val retryAfter: String?
    ) : IOException("服务器返回 HTTP $statusCode"), MediaTransferRetry.HttpFailure

    private const val MAX_SUPPORTED_CONCURRENT_TRANSFERS = 20

    private suspend fun transferAdaptive(context: Context, task: MediaDownloadRecord) {
        val rateEstimator = DownloadRateEstimator()
        val initialElapsed = android.os.SystemClock.elapsedRealtime()
        val transferKind = "media-download"
        val cachedBeforeDownload = AdaptiveMediaDownload.cachedBytes(context, task.id, task.rootPath, task.featureId)
            .coerceAtLeast(task.bytes)
        var lastDiagnosticAt = initialElapsed
        var lastDiagnosticBytes = cachedBeforeDownload
        rateEstimator.addSample(initialElapsed, cachedBeforeDownload)
        var ratePublishedAt = initialElapsed
        try {
            AdaptiveMediaDownload.download(context, task) { total, downloaded, percent ->
                if (!idPaused(task.id)) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val estimate = rateEstimator.addSample(now, downloaded)
                    if (now - lastDiagnosticAt >= 10_000L) {
                        MediaNetworkDiagnostics.logProgress(
                            context,
                            transferKind,
                            task.url,
                            estimate.bytesPerSecond,
                            (downloaded - lastDiagnosticBytes).coerceAtLeast(0L)
                        )
                        lastDiagnosticAt = now
                        lastDiagnosticBytes = downloaded
                    }
                    val estimatedTotal = when {
                        total > 0L -> total
                        percent in 0.1f..100f -> (downloaded * 100f / percent).toLong()
                        else -> task.total
                    }
                    if (now - ratePublishedAt >= 1_000L) {
                        update(context, task.id) {
                            it.copy(
                                bytes = downloaded.coerceAtLeast(it.bytes),
                                total = estimatedTotal.coerceAtLeast(it.total),
                                speed = estimate.bytesPerSecond,
                                speedSampleAtElapsedMs = estimate.lastProgressAtElapsedMs,
                                status = "downloading"
                            )
                        }
                        ratePublishedAt = now
                    }
                }
            }
            if (idPaused(task.id)) {
                update(context, task.id) { it.copy(speed = 0, speedSampleAtElapsedMs = 0L, status = "paused") }
                return
            }
            val downloaded = AdaptiveMediaDownload.cachedBytes(context, task.id, task.rootPath, task.featureId)
            check(downloaded > 0L) { "流媒体清单没有可下载的公开视频分片" }
            update(context, task.id) {
                it.copy(bytes = downloaded, total = downloaded, speed = 0, speedSampleAtElapsedMs = 0L, status = "converting")
            }
            val current = list(context).firstOrNull { it.id == task.id } ?: return
            try {
                val filePath = AdaptiveMediaDownload.exportMedia(context, current)
                update(context, task.id) { it.copy(path = filePath) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                MediaNetworkDiagnostics.logFailure(context, "$transferKind-export", task.url, error, 1)
            }
            update(context, task.id) { it.copy(status = "completed", speed = 0, speedSampleAtElapsedMs = 0L) }
            MediaNetworkDiagnostics.logComplete(context, transferKind, task.url, downloaded, android.os.SystemClock.elapsedRealtime() - initialElapsed)
        } finally {
            AdaptiveMediaDownload.release(task.id, task.featureId)
        }
    }

    private fun mimeFor(extension: String): String = when (extension.lowercase()) {
        "mp4", "m4v" -> "video/mp4"; "webm" -> "video/webm"; "m3u8" -> "application/vnd.apple.mpegurl"; "mkv" -> "video/x-matroska"; "mov" -> "video/quicktime"; "avi" -> "video/x-msvideo"; "3gp" -> "video/3gpp"; else -> "video/*"
    }

    private fun deleteTarget(context: Context, task: MediaDownloadRecord) {
        val path = task.path
        if (path.startsWith("media-cache://")) {
            AdaptiveMediaDownload.delete(context, task.id, task.rootPath, task.featureId)
        } else if (path.startsWith("content://")) {
            val tree = task.rootPath.ifBlank { FeatureDownloadDirectories.path(context, task.featureId) }
            val root = tree.takeIf { it.startsWith("content://") }
                ?.let { DocumentFile.fromTreeUri(context, Uri.parse(it)) }
            val taskFolder = root?.findFile(task.id)
            if (taskFolder != null && taskFolder.isDirectory) {
                check(deleteDocumentTree(taskFolder)) { "无法彻底删除任务目录" }
            } else {
                val document = DocumentFile.fromSingleUri(context, Uri.parse(path))
                check(document == null || !document.exists() || document.delete()) { "无法删除下载文件" }
            }
        } else {
            val root = task.rootPath.takeIf { it.isNotBlank() && !it.startsWith("content://") }
                ?.let(::File)?.canonicalFile ?: File(FeatureDownloadDirectories.path(context, task.featureId)).canonicalFile
            val taskFolder = File(root, task.id).canonicalFile
            require(taskFolder.parentFile == root) { "任务目录路径无效" }
            if (taskFolder.exists()) {
                check(taskFolder.deleteRecursively()) { "无法彻底删除任务目录" }
            } else {
                val file = File(path).canonicalFile
                val partial = File(path + ".part").canonicalFile
                require(file.startsWith(root.path + File.separator)) { "下载文件路径无效" }
                require(partial.startsWith(root.path + File.separator)) { "未完成文件路径无效" }
                check(!file.exists() || file.delete()) { "无法删除下载文件" }
                check(!partial.exists() || partial.delete()) { "无法删除未完成文件" }
            }
        }
    }

    private fun deleteDocumentTree(document: DocumentFile): Boolean {
        if (document.isDirectory && document.listFiles().any { !deleteDocumentTree(it) }) return false
        return !document.exists() || document.delete()
    }

    private fun idPaused(id: String) = id in paused
    private fun update(context: Context, id: String, transform: (MediaDownloadRecord) -> MediaDownloadRecord) {
        mutateRows(context, KEY) { rows -> rows.map { row ->
            if (row.id != id) row else transform(row).let { updated ->
                if (updated.speed <= 0L && updated.speedSampleAtElapsedMs != 0L) {
                    updated.copy(speedSampleAtElapsedMs = 0L)
                } else updated
            }
        } }
    }

    private fun mutateRows(context: Context, key: String, transform: (List<MediaDownloadRecord>) -> List<MediaDownloadRecord>) {
        synchronized(recordsLock) { saveRows(context, key, transform(readRows(context, key))) }
    }

    private fun saveRows(context: Context, key: String, rows: List<MediaDownloadRecord>) {
        val array = JSONArray()
        rows.forEach { array.put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.url).put("path", it.path)
            .put("site", it.siteName).put("created", it.createdAt).put("bytes", it.bytes).put("total", it.total).put("speed", it.speed)
            .put("speedSampleAtElapsedMs", it.speedSampleAtElapsedMs).put("status", it.status).put("rootPath", it.rootPath).put("featureId", it.featureId)
            .put("headers", JSONObject().apply { it.headers.forEach { (name, value) -> put(name, value) } })
            .put("refreshAttemptCount", it.refreshAttemptCount)
            .put("category", it.category)
            .put("refreshContext", it.refreshContext?.let { refresh -> JSONObject()
                .put("siteId", refresh.siteId).put("episodeId", refresh.episodeId)
                .put("episodeTitle", refresh.episodeTitle).put("episodePageUrl", refresh.episodePageUrl)
                .put("seriesTitle", refresh.seriesTitle) })) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, array.toString()).apply()
    }
    private fun readRows(context: Context, key: String): List<MediaDownloadRecord> = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "[]"))
        (0 until array.length()).map { i -> array.getJSONObject(i).toTask() }.sortedBy { it.createdAt }
    }.getOrDefault(emptyList())

    private fun JSONObject.toTask(): MediaDownloadRecord {
        val savedHeaders = optJSONObject("headers")
        val headers = buildMap {
            savedHeaders?.keys()?.forEach { key -> savedHeaders.optString(key).takeIf(String::isNotBlank)?.let { put(key, it) } }
        }
        val category = optString("category")
        return MediaDownloadRecord(
            getString("id"), getString("title"), getString("url"), getString("path"),
            optString("site"), optLong("created"), optLong("bytes"), optLong("total"),
            optLong("speed"), optString("status"), optString("rootPath"), headers,
            optJSONObject("refreshContext")?.let { refresh -> MediaDownloadRefreshContext(
                refresh.optString("siteId"), refresh.optString("episodeId"), refresh.optString("episodeTitle"),
                refresh.optString("episodePageUrl"), refresh.optString("seriesTitle")
            ) }, optInt("refreshAttemptCount"), category,
            optString("featureId"),
            optLong("speedSampleAtElapsedMs")
        )
    }

    private suspend fun refreshDownloadAddress(context: Context, task: MediaDownloadRecord): MediaDownloadRecord? {
        val refresh = task.refreshContext ?: return null
        if (!refresh.episodePageUrl.startsWith("https://", true)) return null
        val refreshed = MediaDownloadAddressRefreshRegistry.refresh(context, task) ?: return null
        if (refreshed.url.isBlank() || refreshed.url == task.url) return null
        if (AdaptiveMediaDownload.isAdaptiveUrl(task.url) != AdaptiveMediaDownload.isAdaptiveUrl(refreshed.url)) return null
        return refreshed.copy(headers = task.headers + refreshed.headers, bytes = 0, total = 0,
            speed = 0, status = "downloading", refreshAttemptCount = task.refreshAttemptCount + 1)
    }
}
