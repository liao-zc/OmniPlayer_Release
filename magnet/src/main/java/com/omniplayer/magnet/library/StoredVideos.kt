package com.omniplayer.magnet

import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import com.omniplayer.magnet.model.*
import com.omniplayer.magnet.engine.TorrentFileManagementPolicy
import com.omniplayer.core.*
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object StoredVideos {
    /** Returns a complete local copy when persisted verified progress or task completion agrees with disk length. */
    fun verifiedLocalFile(task: TorrentTask, file: TaskFile): java.io.File? {
        val completionWasPersisted = task.complete && file.index in task.selected
        if (file.size <= 0L || (file.done < file.size && !completionWasPersisted)) return null
        return listOfNotNull(task.folder, task.destination)
            .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
            .asSequence()
            .map { java.io.File(it, file.path) }
            .firstOrNull { it.isFile && it.length() >= file.size }
    }

    fun fileSource(task: TorrentTask, file: TaskFile): String = Ed2kLink.parse(task.source)?.canonicalUri ?:
        task.source.split('&').filterNot { it.startsWith("so=", true) || it.startsWith("dn=", true) }.joinToString("&") +
            "&so=${file.index}&dn=${java.net.URLEncoder.encode(file.path.substringAfterLast('/'), "UTF-8") }"

    fun sync(context: Context, task: TorrentTask) {
        HistoryStore.update(context,"下载",HistoryEntry(task.title,task.source,0,task.status,done=task.done,size=task.total))
        if (!task.retainedCache || task.clearing || task.stopping) return
        if (task.files.isEmpty()) {
            // Metadata has not arrived yet. Never write a 0-byte placeholder row:
            // it would surface as a permanent «资源 xxxx» ghost with 0% progress.
            // Also purge any placeholder left behind by an older build.
            LibraryStore.removeCachePlaceholder(context, task.source, task.id)
            return
        }
        LibraryStore.removeCachePlaceholder(context, task.source, task.id)
        val failedDeleteStatus = task.status.takeIf { it.startsWith("删除失败") || it.startsWith("清理失败") }
        for (file in task.files.filter { it.video && it.index in task.selected && it.index !in task.deletedFiles && it.index !in task.deletingFiles }) {
            LibraryStore.saveCache(context, LibraryEntry(file.path.substringAfterLast('/'), fileSource(task, file),
                task.unplayableReason.ifBlank { failedDeleteStatus ?: if (file.done >= file.size) "下载完成" else "下载中，可继续播放" }, file.done, file.size, unplayableReason = task.unplayableReason))
        }
    }

    fun queue(current: TorrentTask): List<Pair<TorrentTask, TaskFile>> = TorrentTasks.tasks.values
        .filter { it === current || it.retainedCache || it.download }
        .flatMap { task -> task.files.filter { file ->
            file.video && file.index !in task.deletedFiles && file.index !in task.deletingFiles &&
                file.done > 0
        }.map { task to it } }
        .sortedWith(compareBy<Pair<TorrentTask, TaskFile>> { it.first !== current }.thenBy { it.second.path })

    private const val TRASH_PREFS = "magnet-download-trash"
    private const val TRASH_KEY = "completed"

    fun trash(context: Context): List<LibraryEntry> = runCatching {
        val array = JSONArray(context.getSharedPreferences(TRASH_PREFS, Context.MODE_PRIVATE).getString(TRASH_KEY, "[]"))
        (0 until array.length()).map { index -> array.getJSONObject(index).let { row ->
            LibraryEntry(row.getString("title"), row.getString("source"), row.optString("status"),
                row.optLong("bytes"), row.optLong("total"), row.optLong("time"))
        } }
    }.getOrDefault(emptyList())

    private fun saveTrash(context: Context, entries: List<LibraryEntry>) {
        val array = JSONArray()
        entries.forEach { array.put(JSONObject().put("title", it.title).put("source", it.source)
            .put("status", it.status).put("bytes", it.downloadedBytes).put("total", it.totalBytes).put("time", it.time)) }
        context.getSharedPreferences(TRASH_PREFS, Context.MODE_PRIVATE).edit().putString(TRASH_KEY, array.toString()).apply()
    }

    fun restore(context: Context, source: String) {
        val row = trash(context).firstOrNull { it.source == source } ?: return
        TorrentTasks.obtain(context, row.source, row.title, true)
        saveTrash(context, trash(context).filterNot { it.source == source })
    }

    fun purge(context: Context, source: String) {
        val rows = trash(context)
        val row = rows.firstOrNull { it.source == source } ?: return
        val taskId = TorrentTasks.taskIdForSource(source)
        val index = fileIndex(source)
        val task = runCatching { TorrentTasks.obtain(context, row.source, row.title, true) }.getOrNull()
        if (index != null) {
            if (task != null) {
                TorrentTasks.deleteFiles(task, setOf(index))
                saveTrash(context, rows.filterNot { it.source == source })
            }
            return
        }
        saveTrash(context, rows.filterNot { TorrentTasks.taskIdForSource(it.source) == taskId })
        if (task != null) TorrentTasks.cancel(task, true)
    }

    fun emptyTrash(context: Context) {
        val rows = trash(context)
        val retainedRows = mutableListOf<LibraryEntry>()
        rows.groupBy { TorrentTasks.taskIdForSource(it.source) }.forEach { (id, entries) ->
            val indices = entries.mapNotNull { fileIndex(it.source) }.toSet()
            val fileSpecific = indices.isNotEmpty() && entries.all { fileIndex(it.source) != null }
            val row = entries.first()
            val task = runCatching { TorrentTasks.obtain(context, row.source, row.title, true) }.getOrNull()
            if (fileSpecific) {
                if (task != null) TorrentTasks.deleteFiles(task, indices) else retainedRows += entries
            } else {
                if (task != null) TorrentTasks.cancel(task, true) else retainedRows += entries
            }
        }
        saveTrash(context, retainedRows)
    }

    private fun fileIndex(source: String): Int? =
        Regex("(?i)(?:[?&])so=(\\d+)(?:&|$)").find(source)?.groupValues?.get(1)?.toIntOrNull()

    fun delete(context: Context, kind: String, sources: Set<String>, deleteData: Boolean): String? {
        val grouped = sources.groupBy { source -> TorrentTasks.taskIdForSource(source) }
        if (deleteData && grouped.keys.any { id -> TorrentTasks.tasks[id]?.let { it.stopping || it.clearing || it.moving } == true }) return "文件正在移动或清理，请稍后重试"
        if (deleteData && grouped.keys.any { (TorrentTasks.tasks[it]?.viewers ?: 0) > 0 }) return "请先退出所选视频的播放器，再删除文件"
        val orphanedEntrySources = mutableSetOf<String>()
        for ((id, links) in grouped) {
            val indices = links.mapNotNull(::fileIndex).toSet()
            val fileSpecificDelete = indices.isNotEmpty() && links.all { fileIndex(it) != null }
            val task = TorrentTasks.tasks[id]
            if (task == null) {
                if (deleteData) {
                    val storedRows = (LibraryStore.readDownloads(context) + LibraryStore.readCaches(context))
                        .distinctBy { it.source }
                        .filter { runCatching { TorrentTasks.taskIdForSource(it.source) == id }.getOrDefault(false) }
                        .filter { !fileSpecificDelete || fileIndex(it.source) in indices }
                    val rowsToRetain = storedRows.ifEmpty {
                        links.map { source -> LibraryEntry(sourceTitle(source), source) }
                    }
                    orphanedEntrySources += storedRows.map { it.source }
                    addTrashEntries(context, rowsToRetain.map { entry ->
                        entry.copy(status = "本机文件已删除，资源可重新下载", downloadedBytes = 0L)
                    })
                }
                continue
            }
            val removesWholeTask = TorrentFileManagementPolicy.shouldDeleteWholeTask(
                fileSpecificRequest = fileSpecificDelete
            )
            val selectedFiles = task.selected
            if (deleteData) {
                if (removesWholeTask) {
                    addTrashEntries(context, listOf(LibraryEntry(
                        task.title, task.source, "本机文件已删除，资源可重新下载", task.done, task.total
                    )))
                    TorrentTasks.cancel(task, true)
                } else {
                    val removedFiles = task.files.filter { it.video && it.index in indices && it.index !in task.deletedFiles }
                    addTrashEntries(context, removedFiles.map { file -> LibraryEntry(
                        file.path.substringAfterLast('/'), fileSource(task, file),
                        "本机文件已删除，资源可重新下载", 0L, file.size
                    ) })
                    TorrentTasks.deleteFiles(task, indices)
                }
            } else {
                if (removesWholeTask) {
                    addTrashEntries(context, listOf(LibraryEntry(
                        task.title, task.source, "已移入回收站", task.done, task.total
                    )))
                } else if (fileSpecificDelete) {
                    val selectedFiles = task.files.filter { it.video && it.index in indices && it.index !in task.deletedFiles }
                    addTrashEntries(context, selectedFiles.map { file -> LibraryEntry(
                        file.path.substringAfterLast('/'), fileSource(task, file), "已移入回收站",
                        file.done, file.size
                    ) })
                }
                if (fileSpecificDelete && !removesWholeTask) {
                    TorrentTasks.deselectFiles(task, indices)
                } else {
                    task.selected = selectedFiles - indices
                    if (task.selected.isEmpty() || removesWholeTask) TorrentTasks.cancel(task, false) else TorrentTasks.persist()
                }
            }
        }
        LibraryStore.removeEntries(context, kind, sources + orphanedEntrySources)
        return null
    }

    private fun addTrashEntries(context: Context, entries: List<LibraryEntry>) {
        if (entries.isEmpty()) return
        val currentTrash = trash(context).toMutableList()
        entries.forEach { entry ->
            val index = currentTrash.indexOfFirst { it.source == entry.source }
            if (index >= 0) currentTrash[index] = entry else currentTrash += entry
        }
        saveTrash(context, currentTrash.takeLast(500))
    }

    private fun sourceTitle(source: String): String = Ed2kLink.parse(source)?.name ?: runCatching {
        Regex("(?i)[?&]dn=([^&]+)").find(source)?.groupValues?.get(1)
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            ?.takeIf(String::isNotBlank)
    }.getOrNull() ?: "已删除的下载任务"
}
