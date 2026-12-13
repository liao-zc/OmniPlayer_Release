package com.omniplayer.magnet
import com.omniplayer.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun ManagedLibrary(title: String, entries: List<LibraryEntry>, kind: String,
    onOpen: (LibraryEntry) -> Unit, onRefresh: () -> Unit) {
    val context = LocalContext.current
    var selected by remember(kind) { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var deleteData by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var sortField by remember(kind) { mutableStateOf(TaskSortField.TIME) }
    var descending by remember(kind) { mutableStateOf(true) }
    var showingTrash by remember(kind) { mutableStateOf(false) }
    var renamingEntry by remember { mutableStateOf<LibraryEntry?>(null) }
    var renameText by remember { mutableStateOf("") }
    val displayedEntries = if (kind == "下载" && showingTrash) StoredVideos.trash(context) else entries.toList()
    // MainActivity passes a long-lived SnapshotStateList. Key sorting by its
    // contents so deletes cannot keep rendering a stale list snapshot.
    val entrySnapshot = displayedEntries
    val sortedEntries = remember(entrySnapshot, sortField, descending) {
        TaskListSortPolicy.sort(entrySnapshot, sortField, descending, entrySnapshot.associate { entry -> entry.source to (TorrentTasks.tasks[TorrentTasks.taskIdForSource(entry.source)]?.payloadRate ?: 0) })
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        val availableCount = if (kind == "下载" && showingTrash) displayedEntries.size else if (kind == "下载") displayedEntries.count { entry ->
            if (entry.unplayableReason.isNotBlank() || (entry.totalBytes > 0L && entry.downloadedBytes >= entry.totalBytes)) false
            else TorrentTasks.tasks[TorrentTasks.taskIdForSource(entry.source)]?.complete != true
        } else entries.size
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(if (showingTrash) "下载回收站（$availableCount）" else "$title（$availableCount）", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (kind == "下载") {
                TextButton(onClick = { showingTrash = !showingTrash; selected = emptySet(); onRefresh() }) { Text(if (showingTrash) "返回下载" else "回收站") }
                if (showingTrash && displayedEntries.isNotEmpty()) TextButton(onClick = { deleteData = true; confirm = true }) { Text("清空") }
                com.omniplayer.core.ui.SharedSortMenu(
                    options = TaskSortField.entries.map { it.label },
                    selected = sortField.label,
                    descending = descending,
                    descriptionPrefix = "\u4efb\u52a1\u6392\u5e8f\uff1a",
                    onSelect = { field, isDescending ->
                        sortField = TaskSortField.entries.first { it.label == field }
                        descending = isDescending
                    }
                )
            }
        }
        com.omniplayer.core.ui.ManagementSelectionActions(
            selectedCount = selected.size,
            onSelectAll = { selected = displayedEntries.map { it.source }.toSet() },
            onClearSelection = { selected = emptySet() },
            onDeleteSelected = { deleteData = kind == "\u4e0b\u8f7d"; confirm = true },
            onClearAll = { selected = displayedEntries.map { it.source }.toSet(); deleteData = kind == "\u4e0b\u8f7d"; confirm = true }
        )
        if(kind=="收藏") TextButton(onClick={
            var added=0
            entries.filter { it.source in selected }.forEach { entry -> runCatching {
                val t=TorrentTasks.obtain(context,entry.source,entry.title,true)
                val index=Regex("[?&]so=(\\d+)").find(entry.source)?.groupValues?.get(1)?.toIntOrNull()
                if(index!=null && t.files.isNotEmpty()) TorrentTasks.downloadFile(t, index) else TorrentTasks.download(t)
                added++
            }.onFailure { error=it.localizedMessage.orEmpty() } }
            if(added>0) { error="已添加 $added 个下载任务，请在下载列表查看";onRefresh() }
        },enabled=selected.isNotEmpty()) { Text("下载所选 (${selected.size})") }
        if (displayedEntries.isEmpty()) Text(if (showingTrash) "回收站为空" else "这里暂无记录")
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        fun copyFavoriteLink(entry: LibraryEntry) {
            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(entry.title, entry.source))
            android.widget.Toast.makeText(context, "已复制磁力链接", android.widget.Toast.LENGTH_SHORT).show()
        }
        fun startFavoriteDownload(entry: LibraryEntry) {
            runCatching {
                val task = TorrentTasks.obtain(context, entry.source, entry.title, true)
                val index = Regex("[?&]so=(\\d+)").find(entry.source)?.groupValues?.get(1)?.toIntOrNull()
                if (index != null && task.files.isNotEmpty()) TorrentTasks.downloadFile(task, index) else TorrentTasks.download(task)
            }.onSuccess {
                error = "已添加下载任务，可在下载列表查看"
                onRefresh()
            }.onFailure { error = it.localizedMessage.orEmpty() }
        }
        var favoriteMenu by remember { mutableStateOf<String?>(null) }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sortedEntries, key = { it.source }) { entry ->
                if (kind == "收藏") {
                    ListItem(
                        headlineContent = { Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(entry.status.ifBlank { "磁力播放" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = {
                            Checkbox(entry.source in selected, { checked -> selected = if (checked) selected + entry.source else selected - entry.source })
                        },
                        trailingContent = {
                            Row {
                                IconButton(onClick = {
                                    if (entry.unplayableReason.isNotBlank()) {
                                        val id = Regex("(?i)btih:([a-f0-9]{40})").find(entry.source)?.groupValues?.get(1)?.lowercase()
                                        val task = id?.let { TorrentTasks.tasks[it] }
                                        if (task != null) TorrentTasks.retryUnplayable(context, task)
                                        onRefresh()
                                    } else onOpen(entry)
                                }) { Icon(Icons.Default.PlayArrow, "播放或打开") }
                                IconButton(onClick = { selected = setOf(entry.source); deleteData = false; confirm = true }) {
                                    Icon(Icons.Default.Delete, "删除收藏")
                                }
                                Box {
                                    IconButton(onClick = { favoriteMenu = entry.source }) { Icon(Icons.Default.MoreVert, "更多操作") }
                                    DropdownMenu(expanded = favoriteMenu == entry.source, onDismissRequest = { favoriteMenu = null }) {
                                        DropdownMenuItem(text = { Text("复制磁力链接") }, onClick = { favoriteMenu = null; copyFavoriteLink(entry) })
                                        DropdownMenuItem(text = { Text("下载") }, onClick = { favoriteMenu = null; startFavoriteDownload(entry) })
                                        DropdownMenuItem(text = { Text("重命名") }, onClick = { favoriteMenu = null; renamingEntry = entry; renameText = entry.title })
                                    }
                                }
                            }
                        },
                        modifier = Modifier
                            .clickable { onOpen(entry) }
                            .semantics { contentDescription = "收藏 ${entry.title}" }
                    )
                } else {
                Card {
                val taskId = TorrentTasks.taskIdForSource(entry.source)
                val currentRate = TorrentTasks.tasks[taskId]?.payloadRate ?: 0
                val compactTask = kind == "下载"
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(entry.source in selected, { checked -> selected = if (checked) selected + entry.source else selected - entry.source })
                        val displayedTitle = if (compactTask && entry.unplayableReason.isNotBlank()) "${entry.title} · ${entry.unplayableReason}" else entry.title
                        Text(displayedTitle, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (compactTask && entry.unplayableReason.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    }
                    if (!compactTask && entry.unplayableReason.isNotBlank()) Text(entry.unplayableReason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
                    if (!compactTask && entry.status.isNotBlank() && entry.status != entry.unplayableReason) Text(entry.status, color = if (entry.unplayableReason.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!compactTask && entry.totalBytes > 0) Text("${entry.downloadedBytes / 1024} KB / ${entry.totalBytes / 1024} KB")
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        if (compactTask && showingTrash) {
                            TextButton(onClick = { StoredVideos.restore(context, entry.source); onRefresh() }) { Text("恢复") }
                            TextButton(onClick = { StoredVideos.purge(context, entry.source); onRefresh() }) { Text("永久删除") }
                        } else if (compactTask) {
                            IconButton(onClick = {
                                if (entry.unplayableReason.isNotBlank()) {
                                    val id = Regex("(?i)btih:([a-f0-9]{40})").find(entry.source)?.groupValues?.get(1)?.lowercase()
                                    id?.let { TorrentTasks.tasks[it] }?.let { TorrentTasks.retryUnplayable(context, it); onRefresh() }
                                } else onOpen(entry)
                            }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.PlayArrow, if (entry.unplayableReason.isNotBlank()) "重新尝试 ${entry.title}" else "播放或打开 ${entry.title}")
                            }
                        }
                        if (!compactTask && entry.unplayableReason.isNotBlank()) TextButton(onClick = {
                            val id = Regex("(?i)btih:([a-f0-9]{40})").find(entry.source)?.groupValues?.get(1)?.lowercase()
                            val task = id?.let { TorrentTasks.tasks[it] }
                            if (task != null) TorrentTasks.retryUnplayable(context, task)
                            onRefresh()
                        }) { Text("重新尝试") }
                        if (compactTask && !showingTrash) {
                            val task = TorrentTasks.tasks[taskId]
                            // This list renders one row per file entry (`so=` selector), so every
                            // row action must touch exactly that file. Task-wide resume/stop here
                            // silently paused or restarted every sibling file of the same magnet.
                            val fileIndex = Regex("[?&]so=(\\d+)").find(entry.source)?.groupValues?.get(1)?.toIntOrNull()
                            val file = task?.files?.firstOrNull { it.index == fileIndex }
                            val fileDownloading = task != null && file != null && TorrentTasks.isDownloading(task) && file.index in task.selected
                            val fileComplete = file != null && file.size > 0L && file.done >= file.size
                            IconButton(onClick = {
                                val resolved = task ?: runCatching { TorrentTasks.obtain(context, entry.source, entry.title, false) }.getOrNull()
                                if (resolved != null) {
                                    if (fileIndex != null && resolved.files.any { it.index == fileIndex }) {
                                        if (fileDownloading) TorrentTasks.stopFileDownload(resolved, fileIndex)
                                        else TorrentTasks.downloadFile(resolved, fileIndex)
                                    } else when {
                                        resolved.download && TorrentTasks.isDownloading(resolved) -> TorrentTasks.stopDownload(resolved)
                                        resolved.download && (resolved.paused || resolved.queued) -> TorrentTasks.resume(resolved)
                                        else -> TorrentTasks.download(resolved)
                                    }
                                    onRefresh()
                                }
                            }, modifier = Modifier.size(40.dp), enabled = task?.clearing != true && !fileComplete) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = if (fileDownloading) "\u53d6\u6d88\u4e0b\u8f7d ${entry.title}" else "\u5f00\u59cb\u6216\u7ee7\u7eed\u4e0b\u8f7d ${entry.title}",
                                    tint = if (fileDownloading) Color(0xFFE53935) else Color.Black
                                )
                            }
                        }
                        if (!compactTask) IconButton(onClick = { onOpen(entry) }) { Icon(Icons.Default.PlayArrow, "播放或打开") }
                        if (compactTask && !showingTrash) {
                            IconButton(onClick = { selected = setOf(entry.source); deleteData = true; confirm = true }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.Delete, "删除 ${entry.title}")
                            }
                            val percent = if (entry.totalBytes > 0L) (entry.downloadedBytes * 100 / entry.totalBytes).coerceIn(0, 100) else 0
                            // 仅在未完成且当前有有效速率时显示剩余时间，已完成任务不显示；用计时图标代替中文描述。
                            val remaining = if (currentRate > 0 && entry.totalBytes > entry.downloadedBytes && percent < 100)
                                compactDuration((entry.totalBytes - entry.downloadedBytes) / currentRate) else null
                            Row(Modifier.weight(1f), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text("${compactBytes(entry.downloadedBytes)}/${compactBytes(entry.totalBytes)}  ${compactRate(currentRate)}  ${percent}%",
                                    Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                                if (remaining != null) {
                                    Icon(Icons.Default.Timer, contentDescription = "预计剩余下载时间",
                                        modifier = Modifier.padding(start = 4.dp).size(12.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(" $remaining", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        } else IconButton(onClick = { selected = setOf(entry.source); deleteData = false; confirm = true }) { Icon(Icons.Default.Delete, "删除") }
                    }
                }
                }
            } }
        }
    }
    renamingEntry?.let { entry ->
        AlertDialog(onDismissRequest = { renamingEntry = null }, title = { Text("重命名收藏") },
            text = { OutlinedTextField(value = renameText, onValueChange = { renameText = it }, label = { Text("收藏名称") }, singleLine = true) },
            confirmButton = { TextButton(enabled = renameText.isNotBlank(), onClick = {
                LibraryStore.renameTorrentFavorite(context, entry.source, renameText)
                renamingEntry = null
                onRefresh()
            }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { renamingEntry = null }) { Text("取消") } })
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("删除所选 ${selected.size} 项？") },
        text = { Column {
            Text(if (showingTrash) "将永久删除回收站中的已完成下载文件。" else "勾选删除文件时会永久删除任务文件及其专属文件夹；取消勾选时，已完成下载移入回收站并保留文件。")
            Row { Checkbox(deleteData, { deleteData = it }); Text("同时删除本机下载文件") }
        } }, confirmButton = { TextButton(onClick = {
            if (showingTrash) {
                if (selected.isEmpty()) StoredVideos.emptyTrash(context)
                else selected.forEach { StoredVideos.purge(context, it) }
                error = ""
            } else error = StoredVideos.delete(context, kind, selected, deleteData).orEmpty()
            if (error.isEmpty()) { selected = emptySet(); confirm = false; onRefresh() }
        }) { Text("确认删除") } }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}

private fun compactBytes(value: Long): String {
    if (value < 1024L) return value.toString() + "B"
    val units = listOf("K", "M", "G", "T")
    var size = value.toDouble()
    var unit = -1
    while (size >= 1024.0 && unit < units.lastIndex) { size /= 1024.0; unit++ }
    val number = String.format(java.util.Locale.US, "%.1f", size).removeSuffix(".0")
    return number + units[unit]
}

private fun compactRate(value: Int): String = if (value < 1024) value.coerceAtLeast(0).toString() + "b/s" else compactBytes(value.toLong()).lowercase() + "b/s"

private fun compactDuration(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}
