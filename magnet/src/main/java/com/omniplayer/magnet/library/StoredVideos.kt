package com.omniplayer.magnet
import com.omniplayer.core.*
import android.content.Context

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
            LibraryStore.saveCache(context, LibraryEntry(task.title, task.source, task.unplayableReason.ifBlank { "下载任务，打开后恢复文件列表" }, unplayableReason = task.unplayableReason))
            return
        }
        LibraryStore.removeCachePlaceholder(context, task.source)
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

    fun delete(context: Context, kind: String, sources: Set<String>, deleteData: Boolean): String? {
        val grouped = sources.groupBy { source -> Regex("(?i)btih:([a-f0-9]{40})").find(source)?.groupValues?.get(1)?.lowercase() }
        if (deleteData && grouped.keys.any { id -> TorrentTasks.tasks[id]?.let { it.stopping || it.clearing || it.moving } == true }) return "文件正在移动或清理，请稍后重试"
        if (deleteData && grouped.keys.any { (TorrentTasks.tasks[it]?.viewers ?: 0) > 0 }) return "请先退出所选视频的播放器，再删除文件"
        for ((id, links) in grouped) {
            val task = TorrentTasks.tasks[id] ?: continue
            val indices = links.mapNotNull { Regex("[?&]so=(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }.toSet()
            val selectedFiles = task.selected
            val removesAllSelectedFiles = indices.isEmpty() || selectedFiles.all { it in indices }
            if (deleteData) {
                if (removesAllSelectedFiles) TorrentTasks.cancel(task, true) else TorrentTasks.deleteFiles(task, indices)
            } else {
                task.selected = selectedFiles - indices
                if (task.selected.isEmpty() || removesAllSelectedFiles) TorrentTasks.cancel(task, false) else TorrentTasks.persist()
            }
        }
        LibraryStore.removeEntries(context, kind, sources)
        return null
    }
}
