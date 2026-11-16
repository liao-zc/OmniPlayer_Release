package com.omniplayer.network

import com.omniplayer.network.model.*

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.omniplayer.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class NetworkDownloadTask(
    val id: String,
    val title: String,
    val url: String,
    val path: String,
    val siteName: String,
    val createdAt: Long,
    val bytes: Long = 0,
    val total: Long = 0,
    val speed: Long = 0,
    val status: String = "queued"
) {
    val progress: Int get() = if (total > 0) ((bytes * 100L) / total).toInt().coerceIn(0, 100) else 0
}

/** Resumable public-media downloader. It only downloads the explicitly selected direct media URL. */
object NetworkDownloads {
    private const val PREFS = "network-player-downloads"
    private const val KEY = "tasks"
    private const val TRASH_KEY = "deleted-completed-tasks"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val paused = ConcurrentHashMap.newKeySet<String>()
    private val resumeAfterPause = ConcurrentHashMap.newKeySet<String>()
    private val connections = ConcurrentHashMap<String, HttpURLConnection>()

    internal fun activeJobCount(): Int = jobs.values.count(Job::isActive)

    private fun ensureService(context: Context) {
        val service = android.content.Intent(context, NetworkDownloadService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service)
    }

    fun list(context: Context): List<NetworkDownloadTask> = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until array.length()).map { i -> array.getJSONObject(i).toTask() }.sortedBy { it.createdAt }
    }.getOrDefault(emptyList())

    fun trash(context: Context): List<NetworkDownloadTask> = readRows(context, TRASH_KEY)

    /** Resume interrupted public downloads when the network playback area is opened again. */
    fun resumePending(context: Context) {
        list(context).filter { it.status == "downloading" || it.status == "queued" || it.status.startsWith("failed:") }
            .forEach { resume(context, it.id) }
    }

    fun restore(context: Context, id: String) {
        val removed = trash(context).firstOrNull { it.id == id } ?: return
        saveRows(context, TRASH_KEY, trash(context).filterNot { it.id == id })
        save(context, list(context) + removed.copy(status = if (removed.status == "completed") "completed" else "queued", speed = 0))
        if (removed.status != "completed") resume(context, id)
    }

    fun emptyTrash(context: Context) {
        trash(context).forEach { deleteTarget(context, it.path) }
        saveRows(context, TRASH_KEY, emptyList())
    }

    fun purgeTrash(context: Context, id: String) {
        val removed = trash(context).firstOrNull { it.id == id } ?: return
        deleteTarget(context, removed.path)
        saveRows(context, TRASH_KEY, trash(context).filterNot { it.id == id })
    }

    fun enqueue(context: Context, video: NetworkVideo, siteName: String): String {
        val old = list(context).firstOrNull { it.url == video.mediaUrl }
        if (old != null) { resume(context, old.id); return old.id }
        val ext = video.mediaUrl.substringBefore('?').substringAfterLast('.', "mp4").take(5).lowercase().let {
            if (it in setOf("mp4", "m4v", "m3u8", "webm", "mkv", "mov", "avi", "mpg", "mpeg", "3gp", "ogv", "ts")) it else "mp4"
        }
        val base = video.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(90).ifBlank { "video" }
        val contextPath = NetworkSites.downloadPath(context)
        val filename = "$base.$ext"
        val outputPath = if (contextPath.startsWith("content://")) {
            val root = DocumentFile.fromTreeUri(context, Uri.parse(contextPath)) ?: error("下载目录不可用")
            val safeName = uniqueDocumentName(root, filename)
            (root.createFile(mimeFor(ext), safeName) ?: error("无法在所选目录创建文件")).uri.toString()
        } else {
            val root = NetworkSites.downloadDirectory(context)
            check(root.isDirectory || root.mkdirs()) { "下载目录不可用" }
            File(root, filename).absolutePath
        }
        val row = NetworkDownloadTask(UUID.randomUUID().toString(), video.title, video.mediaUrl, outputPath, siteName, System.currentTimeMillis())
        save(context, list(context) + row)
        resume(context, row.id)
        return row.id
    }

    fun pause(context: Context, id: String) {
        resumeAfterPause -= id
        paused += id
        connections.remove(id)?.disconnect()
        update(context, id) { it.copy(status = "paused", speed = 0) }
    }

    fun resume(context: Context, id: String) {
        ensureService(context.applicationContext)
        jobs[id]?.takeIf { it.isActive }?.let { active ->
            resumeAfterPause += id
            update(context, id) { it.copy(status = "downloading") }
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
        resumeAfterPause -= id
        paused -= id
        update(context, id) { it.copy(status = "downloading") }
        jobs[id] = scope.launch { transfer(context.applicationContext, task) }
    }

    fun delete(context: Context, id: String, removeFile: Boolean = true) {
        resumeAfterPause -= id
        paused += id
        connections.remove(id)?.disconnect()
        jobs.remove(id)?.cancel()
        val row = list(context).firstOrNull { it.id == id }
        if (row != null && removeFile && row.status == "completed") {
            saveRows(context, TRASH_KEY, (trash(context).filterNot { it.id == id } + row.copy(speed = 0)).takeLast(500))
        } else if (row != null && removeFile) {
            deleteTarget(context, row.path)
        }
        save(context, list(context).filterNot { it.id == id })
        paused -= id
    }

    private suspend fun transfer(context: Context, original: NetworkDownloadTask) {
        val isDocument = original.path.startsWith("content://")
        val target = if (isDocument) null else File(original.path)
        val partial = target?.let { File(it.path + ".part") }
        var connection: HttpURLConnection? = null
        try {
            target?.parentFile?.let { check(it.isDirectory || it.mkdirs()) { "无法创建下载目录" } }
            val document = if (isDocument) DocumentFile.fromSingleUri(context, Uri.parse(original.path)) ?: error("下载文件不可用") else null
            val offset = if (document != null) document.length() else partial!!.length()
            connection = (URL(original.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "OmniPlayer/Android")
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
            }
            connections[original.id] = connection
            val code = connection.responseCode
            check(code in 200..299) { "服务器返回 HTTP $code" }
            val append = offset > 0 && code == HttpURLConnection.HTTP_PARTIAL
            if (offset > 0 && !append && partial != null) partial.delete()
            val start = if (append) offset else 0L
            val total = (connection.getHeaderFieldLong("Content-Length", -1L).takeIf { it >= 0 }?.plus(start) ?: 0L)
            var written = start
            var speedStart = System.currentTimeMillis()
            var speedBytes = written
            connection.inputStream.use { input ->
                val output = when {
                    document != null -> context.contentResolver.openOutputStream(document.uri, if (append) "wa" else "wt") ?: error("无法写入所选文件夹")
                    else -> java.io.FileOutputStream(partial!!, append)
                }
                output.buffered().use { outputStream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (idPaused(original.id)) { update(context, original.id) { it.copy(bytes = written, total = total, speed = 0, status = "paused") }; return }
                        val count = input.read(buffer)
                        if (count < 0) break
                        outputStream.write(buffer, 0, count); written += count
                        val now = System.currentTimeMillis()
                        if (now - speedStart >= 1000) {
                            val rate = ((written - speedBytes) * 1000L / (now - speedStart)).coerceAtLeast(0)
                            update(context, original.id) { it.copy(bytes = written, total = total, speed = rate, status = "downloading") }
                            speedStart = now; speedBytes = written
                        }
                    }
                }
            }
            val completed = if (document != null) document.length() == total || total == 0L else {
                partial!!.renameTo(target!!) || (partial.copyTo(target, overwrite = true).length() == partial.length() && partial.delete())
            }
            if (completed) {
                val finalBytes = document?.length() ?: target!!.length()
                update(context, original.id) { it.copy(bytes = finalBytes, total = total, speed = 0, status = "completed") }
            }
        } catch (error: Throwable) {
            if (!idPaused(original.id)) update(context, original.id) { it.copy(speed = 0, status = "failed: ${error.message.orEmpty()}".take(220)) }
        } finally { connections.remove(original.id); connection?.disconnect(); jobs.remove(original.id) }
    }

    private fun uniqueDocumentName(root: DocumentFile, desired: String): String {
        val names = root.listFiles().mapNotNull { it.name }.toSet()
        if (desired !in names) return desired
        val stem = desired.substringBeforeLast('.', desired)
        val ext = desired.substringAfterLast('.', "")
        var index = 1
        while (true) {
            val candidate = if (ext.isBlank()) "$stem ($index)" else "$stem ($index).$ext"
            if (candidate !in names) return candidate
            index++
        }
    }

    private fun mimeFor(extension: String): String = when (extension.lowercase()) {
        "mp4", "m4v" -> "video/mp4"; "webm" -> "video/webm"; "m3u8" -> "application/vnd.apple.mpegurl"; "mkv" -> "video/x-matroska"; "mov" -> "video/quicktime"; "avi" -> "video/x-msvideo"; "3gp" -> "video/3gpp"; else -> "video/*"
    }

    private fun deleteTarget(context: Context, path: String) {
        if (path.startsWith("content://")) runCatching { DocumentFile.fromSingleUri(context, Uri.parse(path))?.delete() }
        else { File(path).delete(); File(path + ".part").delete() }
    }

    private fun idPaused(id: String) = id in paused
    private fun update(context: Context, id: String, transform: (NetworkDownloadTask) -> NetworkDownloadTask) {
        save(context, list(context).map { if (it.id == id) transform(it) else it })
    }
    private fun save(context: Context, rows: List<NetworkDownloadTask>) = saveRows(context, KEY, rows)

    private fun saveRows(context: Context, key: String, rows: List<NetworkDownloadTask>) {
        val array = JSONArray()
        rows.forEach { array.put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.url).put("path", it.path)
            .put("site", it.siteName).put("created", it.createdAt).put("bytes", it.bytes).put("total", it.total).put("speed", it.speed).put("status", it.status)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, array.toString()).apply()
    }
    private fun readRows(context: Context, key: String): List<NetworkDownloadTask> = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "[]"))
        (0 until array.length()).map { i -> array.getJSONObject(i).toTask() }.sortedBy { it.createdAt }
    }.getOrDefault(emptyList())

    private fun JSONObject.toTask() = NetworkDownloadTask(getString("id"), getString("title"), getString("url"), getString("path"), optString("site"), optLong("created"), optLong("bytes"), optLong("total"), optLong("speed"), optString("status"))
}
