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
    var deleteData by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var sortField by remember(kind) { mutableStateOf(TaskSortField.TIME) }
    var descending by remember(kind) { mutableStateOf(true) }
    var showingTrash by remember(kind) { mutableStateOf(false) }
    var renamingEntry by remember { mutableStateOf<LibraryEntry?>(null) }
    var fallbackEntry by remember { mutableStateOf<LibraryEntry?>(null) }
    var renameText by remember { mutableStateOf("") }
    val displayedEntries = if (kind == "下载" && showingTrash) StoredVideos.trash(context) else entries.toList()
    // MagnetHomeActivity passes a long-lived SnapshotStateList. Key sorting by its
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
        }
        if (kind == "下载") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                com.omniplayer.core.ui.ManagementSelectionActions(
                    modifier = Modifier.weight(1f),
                    selectedCount = selected.size,
                    onSelectAll = { selected = displayedEntries.map { it.source }.toSet() },
                    onClearSelection = { selected = emptySet() },
                    onDeleteSelected = { deleteData = false; confirm = true },
                    onClearAll = { selected = displayedEntries.map { it.source }.toSet(); deleteData = false; confirm = true }
                )
                if (showingTrash && displayedEntries.isNotEmpty()) IconButton(onClick = { deleteData = true; confirm = true }) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Delete, "清空回收站")
                }
                TextButton(onClick = { showingTrash = !showingTrash; selected = emptySet(); onRefresh() }) { Text(if (showingTrash) "任务" else "回收站") }
                com.omniplayer.core.ui.SharedSortMenu(
                    options = TaskSortField.entries.map { it.label },
                    selected = sortField.label,
                    descending = descending,
                    descriptionPrefix = "\u4efb\u52a1\u6392\u5e8f：",
                    onSelect = { field, isDescending ->
                        sortField = TaskSortField.entries.first { it.label == field }
                        descending = isDescending
                    }
                )
            }
        } else com.omniplayer.core.ui.ManagementSelectionActions(
            selectedCount = selected.size,
            onSelectAll = { selected = displayedEntries.map { it.source }.toSet() },
            onClearSelection = { selected = emptySet() },
            onDeleteSelected = { deleteData = false; confirm = true },
            onClearAll = { selected = displayedEntries.map { it.source }.toSet(); deleteData = false; confirm = true }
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
                                        val id = runCatching { TorrentTasks.taskIdForSource(entry.source) }.getOrNull()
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
                    val taskId = TorrentTasks.taskIdForSource(entry.source)
                    val torrent = TorrentTasks.tasks[taskId]
                    val fileIndex = Regex("[?&]so=(\\d+)").find(entry.source)?.groupValues?.get(1)?.toIntOrNull()
                    val file = torrent?.files?.firstOrNull { it.index == fileIndex }
                    val fileRate = torrent?.rateForFile(fileIndex)
                    val complete = file?.let { it.size > 0L && it.done >= it.size }
                        ?: (entry.totalBytes > 0L && entry.downloadedBytes >= entry.totalBytes)
                    val downloadedBytes = file?.done ?: entry.downloadedBytes
                    val totalBytes = file?.size ?: entry.totalBytes
                    val downloading = torrent != null && TorrentTasks.isDownloading(torrent) &&
                        (fileIndex == null || fileIndex in torrent.selected)
                    val status = when {
                        showingTrash -> entry.status.ifBlank { "已移入回收站" }
                        complete -> "completed"
                        entry.unplayableReason.isNotBlank() -> "failed: ${entry.unplayableReason}"
                        downloading -> "downloading"
                        torrent?.paused == true -> "paused"
                        torrent?.queued == true -> "queued"
                        else -> entry.status.ifBlank { "queued" }
                    }
                    val downloadTask = com.omniplayer.core.media.MediaDownloadTask(
                        id = entry.source,
                        title = entry.title,
                        url = entry.source,
                        bytes = downloadedBytes,
                        total = totalBytes,
                        speed = fileRate?.bytesPerSecond ?: 0L,
                        status = status,
                        progress = if (totalBytes > 0L) (downloadedBytes * 100 / totalBytes).toInt().coerceIn(0, 100) else 0,
                        createdAt = entry.time,
                        speedSampleAtElapsedMs = fileRate?.lastProgressAtElapsedMs ?: 0L
                    )
                    Column {
                    com.omniplayer.core.ui.DownloadTaskCard(
                        task = downloadTask,
                        selected = entry.source in selected,
                        inTrash = showingTrash,
                        onSelected = { checked -> selected = if (checked) selected + entry.source else selected - entry.source },
                        onPauseResume = {
                            val resolved = torrent ?: runCatching { TorrentTasks.obtain(context, entry.source, entry.title, false) }.getOrNull()
                            if (resolved != null) {
                                if (fileIndex != null && resolved.files.any { it.index == fileIndex }) {
                                    if (downloading) TorrentTasks.stopFileDownload(resolved, fileIndex)
                                    else TorrentTasks.downloadFile(resolved, fileIndex)
                                } else when {
                                    resolved.download && TorrentTasks.isDownloading(resolved) -> TorrentTasks.stopDownload(resolved)
                                    resolved.download && (resolved.paused || resolved.queued) -> TorrentTasks.resume(resolved)
                                    else -> TorrentTasks.download(resolved)
                                }
                                onRefresh()
                            }
                        },
                        onOpen = {
                            if (entry.unplayableReason.isNotBlank()) {
                                taskId.let(TorrentTasks.tasks::get)?.let { TorrentTasks.retryUnplayable(context, it); onRefresh() }
                            } else onOpen(entry)
                        },
                        onDelete = { selected = setOf(entry.source); deleteData = true; confirm = true },
                        onRestore = { StoredVideos.restore(context, entry.source); onRefresh() },
                        onPurge = { StoredVideos.purge(context, entry.source); onRefresh() },
                        actionEnabled = !complete && torrent?.clearing != true
                    )
                    if (kind == "涓嬭浇" && entry.unplayableReason.isNotBlank() &&
                        entry.source.startsWith("magnet:", ignoreCase = true)) {
                        TextButton(onClick = { fallbackEntry = entry }) { Text("通过电驴网络查找此资源") }
                    }
                    }
                }
            } }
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
    fallbackEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { fallbackEntry = null },
            title = { Text("使用电驴网络查找？") },
            text = { Text("将用 eMule 服务端和 Kad 按资源名称搜索。选择结果后，电驴负责下载，视频仍由磁力播放器播放。") },
            confirmButton = { TextButton(onClick = {
                val query = TorrentTasks.tasks[TorrentTasks.taskIdForSource(entry.source)]?.title
                    ?.takeIf { it.isNotBlank() } ?: entry.title
                fallbackEntry = null
                context.startActivity(com.omniplayer.magnet.protocol.ed2k.Ed2kSearchActivity.intent(context, query))
            }) { Text("开始搜索") } },
            dismissButton = { TextButton(onClick = { fallbackEntry = null }) { Text("取消") } }
        )
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("删除所选 ${selected.size} 项？") },
        text = { Column {
            Text(if (showingTrash) "将永久删除回收站中的下载文件。" else "勾选删除文件时会永久删除任务文件及其专属文件夹；取消勾选时，任务移入回收站并保留已有文件。")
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
