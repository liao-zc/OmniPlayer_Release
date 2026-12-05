package com.omniplayer.magnet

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

    fun fileSource(task: TorrentTask, file: TaskFile): String =
        task.source.split('&').filterNot { it.startsWith("so=", true) || it.startsWith("dn=", true) }.joinToString("&") +
            "&so=${file.index}&dn=${java.net.URLEncoder.encode(file.path.substringAfterLast('/'), "UTF-8") }"

    fun sync(context: Context, task: TorrentTask) {
        HistoryStore.update(context,"下载",HistoryEntry(task.title,"magnet:?xt=urn:btih:${task.id}",0,task.status,done=task.done,size=task.total))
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
        if (task != null && index != null && !TorrentFileManagementPolicy.shouldDeleteWholeTask(
                fileSpecificRequest = true,
                existingFileIndices = task.files.map { it.index }.filter { it !in task.deletedFiles }.toSet(),
                requestedFileIndices = setOf(index)
            )) {
            TorrentTasks.deleteFiles(task, setOf(index))
            saveTrash(context, rows.filterNot { it.source == source })
            return
        }
        saveTrash(context, rows.filterNot { TorrentTasks.taskIdForSource(it.source) == taskId })
        runCatching { TorrentTasks.cancel(TorrentTasks.obtain(context, row.source, row.title, true), true) }
    }

    fun emptyTrash(context: Context) {
        val rows = trash(context)
        saveTrash(context, emptyList())
        rows.groupBy { TorrentTasks.taskIdForSource(it.source) }.forEach { (id, entries) ->
            val indices = entries.mapNotNull { fileIndex(it.source) }.toSet()
            val fileSpecific = indices.isNotEmpty() && entries.all { fileIndex(it.source) != null }
            val row = entries.first()
            val task = runCatching { TorrentTasks.obtain(context, row.source, row.title, true) }.getOrNull()
            if (task != null && fileSpecific && !TorrentFileManagementPolicy.shouldDeleteWholeTask(
                    fileSpecificRequest = true,
                    existingFileIndices = task.files.map { it.index }.filter { it !in task.deletedFiles }.toSet(),
                    requestedFileIndices = indices
                )) {
                TorrentTasks.deleteFiles(task, indices)
            } else {
                runCatching { TorrentTasks.cancel(task ?: TorrentTasks.obtain(context, row.source, row.title, true), true) }
            }
        }
    }

    private fun fileIndex(source: String): Int? =
        Regex("(?i)(?:[?&])so=(\\d+)(?:&|$)").find(source)?.groupValues?.get(1)?.toIntOrNull()

    fun delete(context: Context, kind: String, sources: Set<String>, deleteData: Boolean): String? {
        val grouped = sources.groupBy { source -> Regex("(?i)btih:([a-f0-9]{40})").find(source)?.groupValues?.get(1)?.lowercase() }
        if (deleteData && grouped.keys.any { id -> TorrentTasks.tasks[id]?.let { it.stopping || it.clearing || it.moving } == true }) return "文件正在移动或清理，请稍后重试"
        if (deleteData && grouped.keys.any { (TorrentTasks.tasks[it]?.viewers ?: 0) > 0 }) return "请先退出所选视频的播放器，再删除文件"
        for ((id, links) in grouped) {
            val task = TorrentTasks.tasks[id] ?: continue
            val indices = links.mapNotNull(::fileIndex).toSet()
            val fileSpecificDelete = indices.isNotEmpty() && links.all { fileIndex(it) != null }
            val remainingFileIndices = task.files.map { it.index }.filter { it !in task.deletedFiles }.toSet()
            val removesWholeTask = TorrentFileManagementPolicy.shouldDeleteWholeTask(
                fileSpecificRequest = fileSpecificDelete,
                existingFileIndices = remainingFileIndices,
                requestedFileIndices = indices
            )
            val selectedFiles = task.selected
            if (deleteData) {
                // The dialog explicitly requests disk deletion. A completed
                // task must not be silently moved to the recoverable trash.
                if (removesWholeTask) TorrentTasks.cancel(task, true)
                else TorrentTasks.deleteFiles(task, indices)
            } else {
                if ((removesWholeTask && task.complete) || fileSpecificDelete) {
                    val completedFiles = task.files.filter { it.video && it.index in indices && it.index !in task.deletedFiles }
                    if (completedFiles.isNotEmpty() && completedFiles.all { verifiedLocalFile(task, it) != null }) {
                        val currentTrash = trash(context).toMutableList()
                        completedFiles.forEach { file ->
                            val entrySource = fileSource(task, file)
                            if (currentTrash.none { it.source == entrySource }) currentTrash += LibraryEntry(
                                file.path.substringAfterLast('/'), entrySource, "下载完成", file.size, file.size
                            )
                        }
                        saveTrash(context, currentTrash.takeLast(500))
                    }
                }
                if (fileSpecificDelete && !removesWholeTask) {
                    TorrentTasks.deselectFiles(task, indices)
                } else {
                    task.selected = selectedFiles - indices
                    if (task.selected.isEmpty() || removesWholeTask) TorrentTasks.cancel(task, false) else TorrentTasks.persist()
                }
            }
        }
        LibraryStore.removeEntries(context, kind, sources)
        return null
    }
}
