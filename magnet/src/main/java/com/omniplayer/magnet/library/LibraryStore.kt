package com.omniplayer.magnet

import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import com.omniplayer.magnet.model.*
import com.omniplayer.core.*
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class LibraryEntry(
    val title: String,
    val source: String,
    val status: String = "",
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val time: Long = System.currentTimeMillis(),
    val position: Long = 0,
    val duration: Long = 0,
    val unplayableReason: String = "",
    /** "torrent" favorites retain the whole parse result; older rows default to a file favorite. */
    val favoriteScope: String = "file"
)

object LibraryStore {
    private const val PREFS = "player-settings"
    private const val DOWNLOADS = "download-entries"
    private const val FAVORITES = "favorite-entries"
    private const val PLAYBACKS = "playback-entries"

    /**
     * Resolve a real, distinct title so several active tasks never flash the
     * same «磁力资源» placeholder. Prefer the row title, then the magnet/file
     * `dn=` display name, then a stable short-hash label.
     */
    private fun resolvedTitle(title: String, source: String): String {
        val trimmed = title.trim()
        if (trimmed.isNotEmpty() && trimmed != "磁力资源") return trimmed
        Ed2kLink.parse(source)?.let { return it.name }
        Regex("(?i)[?&]dn=([^&]+)").find(source)?.groupValues?.get(1)?.let { raw ->
            val decoded = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrNull()?.trim()
            if (!decoded.isNullOrEmpty() && decoded != "磁力资源") return decoded
        }
        val hash = Regex("(?i)btih:([a-f0-9]{8})").find(source)?.groupValues?.get(1)
        return if (hash != null) "资源 ${hash.lowercase()}" else "磁力资源"
    }

    @Synchronized
    fun readDownloads(context: Context): List<LibraryEntry> = read(context, DOWNLOADS).sortedWith(compareBy<LibraryEntry> { it.time }.thenBy { it.source })

    /** Drop download-list rows whose backing task identity was rejected during restore. */
    @Synchronized
    fun pruneOrphanDownloads(context: Context, validTaskIds: Set<String>) {
        val seen = mutableSetOf<String>()
        val current = read(context, DOWNLOADS)
        val valid = current.filter { entry ->
            // A task-level row (no `so=` selector) with 0 bytes is a metadata-not-ready
            // placeholder from an older build, never a real download entry — drop it.
            if (entry.totalBytes <= 0L && !entry.source.contains(Regex("[?&]so=")) && Ed2kLink.parse(entry.source) == null) return@filter false
            val id = runCatching { TorrentTasks.taskIdForSource(entry.source) }.getOrNull()
            if (id == null || id !in validTaskIds) return@filter false
            val fileIndex = Regex("(?i)[?&]so=(\\d+)(?:&|$)").find(entry.source)?.groupValues?.get(1) ?: "task"
            seen.add("$id:$fileIndex")
        }
        if (valid.size != current.size) write(context, DOWNLOADS, valid)
    }

    @Synchronized
    fun readFavorites(context: Context): List<LibraryEntry> = read(context, FAVORITES)

    @Synchronized
    fun removeFavoriteBySource(context: Context, source: String) {
        write(context, FAVORITES, read(context, FAVORITES).filterNot { it.source == source })
    }

    @Synchronized
    fun readPlaybacks(context: Context): List<LibraryEntry> = read(context, PLAYBACKS)

    @Synchronized
    fun playbackPosition(context: Context, taskId: String, fileIndex: Int): Long {
        return playback(context, taskId, fileIndex)?.position?.coerceAtLeast(0) ?: 0L
    }

    @Synchronized
    fun playbackDuration(context: Context, taskId: String, fileIndex: Int): Long =
        playback(context, taskId, fileIndex)?.duration?.coerceAtLeast(0) ?: 0L

    private fun playback(context: Context, taskId: String, fileIndex: Int): LibraryEntry? {
        return read(context, PLAYBACKS).firstOrNull { entry ->
            TorrentTasks.taskIdForSource(entry.source) == taskId &&
                (Regex("(?i)(?:[?&])so=$fileIndex(?:&|$)").containsMatchIn(entry.source) ||
                    (fileIndex == 0 && Ed2kLink.parse(entry.source) != null))
        }
    }

    @Synchronized
    fun addPlayback(context: Context, title: String, source: String, position: Long = 0, duration: Long = 0) {
        HistoryStore.record(context,"播放",HistoryEntry(title,source,System.currentTimeMillis(),position=position,duration=duration))
        val values = read(context, PLAYBACKS).toMutableList()
        values.removeAll { it.source == source }
        val warning = taskFor(source)?.unplayableReason.orEmpty()
        values.add(0, LibraryEntry(resolvedTitle(title, source), source, warning.ifBlank { "最近播放" },position=position,duration=duration,unplayableReason=warning))
        write(context, PLAYBACKS, values.take(100))
    }

    @Synchronized
    fun addFavorite(context: Context, title: String, source: String) {
        val values = read(context, FAVORITES).toMutableList()
        val existing = values.indexOfFirst { it.source == source }
            val warning = taskFor(source)?.unplayableReason.orEmpty()
            val entry = LibraryEntry(resolvedTitle(title, source), source, warning.ifBlank { "已收藏" }, unplayableReason = warning)
        if (existing >= 0) values[existing] = entry else values.add(0, entry)
        write(context, FAVORITES, values)
    }

    @Synchronized
    fun isTorrentFavorite(context: Context, source: String): Boolean {
        val id = runCatching { TorrentTasks.taskIdForSource(source) }.getOrNull()
        return read(context, FAVORITES).any { entry ->
            entry.favoriteScope == "torrent" && if (id != null)
                runCatching { TorrentTasks.taskIdForSource(entry.source) }.getOrNull() == id
            else canonicalTorrentSource(entry.source) == canonicalTorrentSource(source)
        }
    }

    @Synchronized
    fun addTorrentFavorite(context: Context, title: String, source: String) {
        val canonical = canonicalTorrentSource(source)
        val id = runCatching { TorrentTasks.taskIdForSource(canonical) }.getOrNull()
        val rows = read(context, FAVORITES).toMutableList()
        rows.removeAll { entry -> entry.favoriteScope == "torrent" &&
            if (id != null) runCatching { TorrentTasks.taskIdForSource(entry.source) }.getOrNull() == id
            else canonicalTorrentSource(entry.source) == canonical
        }
        rows.add(0, LibraryEntry(title.trim().ifBlank { "磁力解析结果" }, canonical, "已收藏解析结果", favoriteScope = "torrent"))
        write(context, FAVORITES, rows)
    }

    @Synchronized
    fun removeTorrentFavorite(context: Context, source: String) {
        val id = runCatching { TorrentTasks.taskIdForSource(source) }.getOrNull()
        write(context, FAVORITES, read(context, FAVORITES).filterNot { entry ->
            entry.favoriteScope == "torrent" && if (id != null)
                runCatching { TorrentTasks.taskIdForSource(entry.source) }.getOrNull() == id
            else canonicalTorrentSource(entry.source) == canonicalTorrentSource(source)
        })
    }

    @Synchronized
    fun renameTorrentFavorite(context: Context, source: String, newTitle: String) {
        val title = newTitle.trim().ifBlank { return }
        val values = read(context, FAVORITES)
        if (values.none { it.source == source }) return
        write(context, FAVORITES, values.map { if (it.source == source) it.copy(title = title) else it })
    }

    private fun canonicalTorrentSource(source: String): String =
        Ed2kLink.parse(source)?.canonicalUri ?: source
            .replace(Regex("([?&])so=\\d+(&)?")) { match -> if (match.groupValues[2].isNotEmpty()) match.groupValues[1] else "" }

    @Synchronized
    fun updateDownload(context: Context, title: String, source: String, status: String, downloaded: Long = 0, total: Long = 0) {
        val hash = runCatching { TorrentTasks.taskIdForSource(source) }.getOrNull()
        if (hash != null && TorrentTasks.wasExplicitlyDeleted(context, hash)) return
        val task = TorrentTasks.tasks[hash]
        if (task != null && task.files.isEmpty()) {
            // Metadata discovery calls this updater before a torrent has a file
            // list. Persisting that task-level 0/0 row creates a visible
            // «资源 <hash>» ghost in the download list. Remove legacy copies at
            // this write boundary so periodic updates cannot recreate them.
            val existingRows = read(context, DOWNLOADS)
            val cleanedRows = existingRows.filterNot { entry ->
                entry.downloadedBytes <= 0L && entry.totalBytes <= 0L &&
                    !entry.source.contains(Regex("(?i)[?&]so=\\d+")) &&
                    runCatching { TorrentTasks.taskIdForSource(entry.source) == task.id }.getOrDefault(false)
            }
            if (cleanedRows.size != existingRows.size) write(context, DOWNLOADS, cleanedRows)
            return
        }
        if (task != null && task.files.isNotEmpty()) {
            val existingRows = read(context, DOWNLOADS)
            val oldTaskRows = existingRows.filter { runCatching { TorrentTasks.taskIdForSource(it.source) == task.id }.getOrDefault(false) }
            val initialTime = oldTaskRows.map { it.time }.filter { it > 0L }.minOrNull()
                ?: task.downloadCreatedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            val rows = existingRows.filterNot {
                runCatching { TorrentTasks.taskIdForSource(it.source) == task.id }.getOrDefault(false) &&
                    !Regex("(?i)[?&]so=\\d+(?:&|$)").containsMatchIn(it.source)
            }.toMutableList()
            task.files.filter {
                it.index in task.selected && it.index !in task.deletedFiles && it.index !in task.deletingFiles
            }.forEach { file ->
                val warning = task.unplayableReason
                val source = StoredVideos.fileSource(task, file)
                val fileTime = oldTaskRows.firstOrNull { it.source == source }?.time?.takeIf { it > 0L } ?: initialTime
                val entry = LibraryEntry(file.path.substringAfterLast('/'), source, warning.ifBlank { status }, file.done, file.size, time = fileTime, unplayableReason = warning)
                val existingIndex = rows.indexOfFirst { it.source == source }
                if (existingIndex >= 0) rows[existingIndex] = entry else rows.add(entry)
            }
            write(context, DOWNLOADS, rows.sortedWith(compareBy<LibraryEntry> { it.time }.thenBy { it.source })); return
        }
        val values = read(context, DOWNLOADS).toMutableList()
        val existing = values.indexOfFirst { it.source == source }
        val stableTime = values.getOrNull(existing)?.time?.takeIf { it > 0L } ?: task?.downloadCreatedAt?.takeIf { it > 0L } ?: System.currentTimeMillis()
        val entry = LibraryEntry(resolvedTitle(title, source), source, status, downloaded.coerceAtLeast(0), total.coerceAtLeast(0), time = stableTime)
        if (existing >= 0) values[existing] = entry else values.add(0, entry)
        write(context, DOWNLOADS, values.sortedWith(compareBy<LibraryEntry> { it.time }.thenBy { it.source }))
    }

    @Synchronized
    fun removeDownload(context: Context, source: String) {
        val id = runCatching { TorrentTasks.taskIdForSource(source) }.getOrNull()
        write(context, DOWNLOADS, read(context, DOWNLOADS).filterNot {
            if (id == null) it.source == source else runCatching { TorrentTasks.taskIdForSource(it.source) == id }.getOrDefault(false)
        })
    }

    @Synchronized
    fun removeTaskDownloads(context: Context, taskId: String) {
        write(context, DOWNLOADS, read(context, DOWNLOADS).filterNot { entry ->
            runCatching { TorrentTasks.taskIdForSource(entry.source) }.getOrNull() == taskId
        })
    }

    @Synchronized
    fun readCaches(context: Context): List<LibraryEntry> = read(context, "cache-entries").sortedByDescending { it.time }
    /** Fold historical partial-playback entries into the single visible download library. */
    @Synchronized
    fun migrateCachesToDownloads(context: Context) {
        val oldRows = readCaches(context)
        if (oldRows.isEmpty()) return
        val downloads = read(context, DOWNLOADS).associateBy { it.source }.toMutableMap()
        oldRows.forEach { old ->
            val current = downloads[old.source]
            downloads[old.source] = if (current == null) old.copy(status = "已保存的数据") else current.copy(
                downloadedBytes = maxOf(current.downloadedBytes, old.downloadedBytes),
                totalBytes = maxOf(current.totalBytes, old.totalBytes),
                time = minOf(current.time.takeIf { it > 0 } ?: old.time, old.time.takeIf { it > 0 } ?: current.time)
            )
        }
        write(context, DOWNLOADS, downloads.values.sortedBy { it.time })
        write(context, "cache-entries", emptyList())
    }
    @Synchronized
    fun saveCache(context: Context, entry: LibraryEntry) {
        val rows = read(context, DOWNLOADS).toMutableList()
        val existing = rows.indexOfFirst { it.source == entry.source }
        val previous = rows.getOrNull(existing)
        val normalized = entry.copy(
            title = resolvedTitle(entry.title, entry.source),
            status = entry.unplayableReason.ifBlank {
                entry.status.takeIf { it.startsWith("删除失败") || it.startsWith("清理失败") }
                    ?: if (entry.totalBytes > 0 && entry.downloadedBytes >= entry.totalBytes) "下载完成" else "下载中，可播放"
            },
            time = previous?.time?.takeIf { it > 0 } ?: entry.time
        )
        if (existing >= 0) rows[existing] = normalized else rows.add(0, normalized)
        write(context, DOWNLOADS, rows.sortedBy { it.time })
    }
    @Synchronized
    fun removeEntries(context: Context, kind: String, sources: Set<String>) {
        val key = when (kind) { "缓存" -> "cache-entries"; "下载" -> DOWNLOADS; "收藏" -> FAVORITES; else -> PLAYBACKS }
        write(context, key, read(context, key).filter { it.source !in sources })
    }
    @Synchronized
    fun removeFileReferences(context: Context, id: String, indices: Set<Int>) {
        for (key in listOf("cache-entries", DOWNLOADS, PLAYBACKS, FAVORITES)) write(context, key, read(context, key).filterNot {
            runCatching { TorrentTasks.taskIdForSource(it.source) == id }.getOrDefault(false) &&
                (Regex("[?&]so=(\\d+)").find(it.source)?.groupValues?.get(1)?.toIntOrNull() in indices ||
                    (Ed2kLink.parse(it.source) != null && 0 in indices))
        })
    }

    @Synchronized
    fun removeTaskCaches(context: Context, id: String) {
        write(context, "cache-entries", readCaches(context).filterNot {
            runCatching { TorrentTasks.taskIdForSource(it.source) == id }.getOrDefault(false)
        })
    }
    @Synchronized
    fun markUnplayable(context: Context, task: TorrentTask, reason: String) {
        for (key in listOf(DOWNLOADS, FAVORITES, PLAYBACKS, "cache-entries")) {
            val rows = read(context, key).map { entry ->
                if (runCatching { TorrentTasks.taskIdForSource(entry.source) == task.id }.getOrDefault(false)) entry.copy(status = reason, unplayableReason = reason) else entry
            }
            write(context, key, rows)
        }
    }

    @Synchronized
    fun clearUnplayable(context: Context, task: TorrentTask) {
        for (key in listOf(DOWNLOADS, FAVORITES, PLAYBACKS, "cache-entries")) {
            val rows = read(context, key).map { entry ->
                if (runCatching { TorrentTasks.taskIdForSource(entry.source) == task.id }.getOrDefault(false)) entry.copy(status = "已重新尝试连接", unplayableReason = "") else entry
            }
            write(context, key, rows)
        }
    }

    private fun taskFor(source: String): TorrentTask? {
        val hash = runCatching { TorrentTasks.taskIdForSource(source) }.getOrNull() ?: return null
        return TorrentTasks.tasks[hash]
    }
    @Synchronized
    fun removeCachePlaceholder(context: Context, source: String, taskId: String) {
        val isGhost = { entry: LibraryEntry ->
            entry.totalBytes <= 0L && !entry.source.contains(Regex("[?&]so=")) &&
                (entry.source == source || (taskId.isNotEmpty() && runCatching { TorrentTasks.taskIdForSource(entry.source) == taskId }.getOrDefault(false)))
        }
        for (key in listOf(DOWNLOADS, "cache-entries")) {
            val rows = read(context, key)
            val cleaned = rows.filterNot(isGhost)
            if (cleaned.size != rows.size) write(context, key, cleaned)
        }
    }
    private fun read(context: Context, key: String): List<LibraryEntry> = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "[]"))
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val source = item.optString("source")
            LibraryEntry(
                title = resolvedTitle(item.optString("title"), source),
                source = source,
                status = item.optString("status"),
                downloadedBytes = item.optLong("downloaded"),
                totalBytes = item.optLong("total"), time=item.optLong("time",0), position=item.optLong("position"), duration=item.optLong("duration")
                , unplayableReason = item.optString("unplayableReason")
                , favoriteScope = item.optString("favoriteScope", "file")
            ).takeIf { it.source.isNotBlank() }
        }
    }.getOrDefault(emptyList())

    private fun write(context: Context, key: String, values: List<LibraryEntry>) {
        val array = JSONArray()
        values.forEach { entry ->
            array.put(JSONObject()
                .put("title", entry.title)
                .put("source", entry.source)
                .put("status", entry.status)
                .put("downloaded", entry.downloadedBytes)
                .put("total", entry.totalBytes).put("time",entry.time).put("position",entry.position).put("duration",entry.duration)
                .put("unplayableReason", entry.unplayableReason)
                .put("favoriteScope", entry.favoriteScope))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, array.toString()).apply()
        if(key==DOWNLOADS || key=="cache-entries") values.forEach { entry -> HistoryStore.update(context,if(key==DOWNLOADS) "下载" else "缓存", HistoryEntry(entry.title,entry.source,entry.time,entry.status,done=entry.downloadedBytes,size=entry.totalBytes)) }
    }
}
