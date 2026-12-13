package com.omniplayer.movie

import android.content.Intent
import java.net.URL
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.omniplayer.core.media.PlaybackGatewayRegistry
import com.omniplayer.core.media.PlaybackRequest
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.media.MediaDownloadTask
import com.omniplayer.core.media.MediaDownloadRequest
import com.omniplayer.core.ui.OmniBottomNavigation
import com.omniplayer.core.ui.OmniNavigationIcons
import com.omniplayer.core.ui.OmniNavigationItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class MovieTab { Browse, Tasks, Favorites, History }
private enum class MovieHistoryKind(val label: String, val key: String) {
    Search("搜索", MovieLibrary.SEARCH_RECORDS_KEY),
    Playback("播放", MovieLibrary.HISTORY_KEY),
    Download("下载", MovieLibrary.DOWNLOAD_RECORDS_KEY)
}

class MovieHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MediaDownloadGatewayRegistry.resumePending(this, "movie")
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79))) {
                var sources by remember { mutableStateOf(MovieSources.load(this@MovieHomeActivity).filter { it.enabled && it.available != false }) }
                var selected by remember { mutableStateOf(MovieSources.selected(this@MovieHomeActivity, sources)) }
                var query by remember { mutableStateOf("") }
                var rows by remember { mutableStateOf(emptyList<MovieItem>()) }
                var busy by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf("") }
                var tab by remember { mutableStateOf(MovieTab.Browse) }
                var historyKind by remember { mutableStateOf(MovieHistoryKind.Playback) }
                var showSources by remember { mutableStateOf(false) }
                var showSearchHistory by remember { mutableStateOf(false) }
                var searchHistory by remember { mutableStateOf(MovieLibrary.searchHistory(this@MovieHomeActivity)) }
                var downloadTasks by remember { mutableStateOf(emptyList<MediaDownloadTask>()) }
                var downloadTrash by remember { mutableStateOf(emptyList<MediaDownloadTask>()) }
                var showTrash by remember { mutableStateOf(false) }
                var selectedIds by remember { mutableStateOf(emptySet<String>()) }
                var confirmTaskDelete by remember { mutableStateOf(false) }
                var deleteTaskFiles by remember { mutableStateOf(true) }
                val scope = rememberCoroutineScope()
                val lifecycleOwner = LocalLifecycleOwner.current

                fun requestTaskDelete(ids: Set<String>) {
                    selectedIds = ids
                    confirmTaskDelete = ids.isNotEmpty()
                }

                fun load(keyword: String = "") {
                    if (keyword.isNotBlank()) {
                        MovieLibrary.recordSearch(this@MovieHomeActivity, keyword)
                        searchHistory = MovieLibrary.searchHistory(this@MovieHomeActivity)
                    }
                    val source = selected ?: run {
                        rows = emptyList()
                        error = "请先在影播设置中添加并启用接口源"
                        return
                    }
                    busy = true
                    error = ""
                    tab = MovieTab.Browse
                    scope.launch {
                        val result = runCatching { withContext(Dispatchers.IO) { MovieCatalog.fetch(source, keyword, this@MovieHomeActivity) } }
                        result.onSuccess { found ->
                            rows = found
                            if (found.isEmpty()) error = "${source.name} 暂无推荐内容，试试搜索或切换接口源"
                        }.onFailure {
                            rows = emptyList()
                            error = "${source.name} 加载失败：${it.localizedMessage ?: "请检查网络"}"
                        }
                        busy = false
                    }
                }

                fun historyRecords(): List<MovieRecord> = when (historyKind) {
                    MovieHistoryKind.Search -> MovieLibrary.searchRecords(this@MovieHomeActivity)
                    MovieHistoryKind.Playback -> MovieLibrary.history(this@MovieHomeActivity)
                    MovieHistoryKind.Download -> MovieLibrary.downloadRecords(this@MovieHomeActivity)
                }

                fun showLibrary(target: MovieTab) {
                    tab = target
                    selectedIds = emptySet()
                    error = ""
                    if (target == MovieTab.Tasks) {
                        downloadTasks = MediaDownloadGatewayRegistry.tasks(this@MovieHomeActivity, "movie")
                        downloadTrash = MediaDownloadGatewayRegistry.trash(this@MovieHomeActivity, "movie")
                    }
                    rows = when (target) {
                        MovieTab.Tasks -> emptyList()
                        MovieTab.Favorites -> MovieLibrary.favorites(this@MovieHomeActivity).map { it.toMovieItem() }
                        MovieTab.History -> historyRecords().map { it.toMovieItem() }
                        MovieTab.Browse -> rows
                    }
                }

                DisposableEffect(lifecycleOwner, tab, historyKind) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            searchHistory = MovieLibrary.searchHistory(this@MovieHomeActivity)
                            when (tab) {
                                MovieTab.Tasks -> {
                                    downloadTasks = MediaDownloadGatewayRegistry.tasks(this@MovieHomeActivity, "movie")
                                    downloadTrash = MediaDownloadGatewayRegistry.trash(this@MovieHomeActivity, "movie")
                                }
                                MovieTab.Favorites -> rows = MovieLibrary.favorites(this@MovieHomeActivity).map { it.toMovieItem() }
                                MovieTab.History -> rows = historyRecords().map { it.toMovieItem() }
                                MovieTab.Browse -> Unit
                            }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                LaunchedEffect(selected?.id) {
                    rows = emptyList()
                    load()
                }
                BackHandler(enabled = tab != MovieTab.Browse) { showLibrary(MovieTab.Browse) }

                LaunchedEffect(tab, showTrash) {
                    if (tab == MovieTab.Tasks) while (true) {
                        downloadTasks = MediaDownloadGatewayRegistry.tasks(this@MovieHomeActivity, "movie")
                        downloadTrash = MediaDownloadGatewayRegistry.trash(this@MovieHomeActivity, "movie")
                        kotlinx.coroutines.delay(1000)
                    }
                }

                Scaffold(
                    modifier = Modifier.safeDrawingPadding(),
                    containerColor = Color(0xFFF3F7F8),
                    topBar = {
                        Column {
                            Row(
                                Modifier.fillMaxWidth().height(56.dp).background(Color.White).padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { if (tab == MovieTab.Browse) finish() else showLibrary(MovieTab.Browse) }) {
                                    Icon(Icons.Default.ArrowBack, "返回")
                                }
                                Text("影视播放", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                IconButton(onClick = { startActivity(Intent(this@MovieHomeActivity, MovieSettingsActivity::class.java)) }) {
                                    Icon(Icons.Default.Settings, "影播设置")
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().background(Color(0xFF087F79)).padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    modifier = Modifier.weight(1f).heightIn(min = 58.dp),
                                    singleLine = true,
                                    placeholder = {},
                                    shape = RoundedCornerShape(18.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        unfocusedContainerColor = Color.White,
                                        focusedContainerColor = Color.White
                                    ),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { load(query.trim()) })
                                )
                                IconButton(onClick = { load(query.trim()) }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Default.Search, "搜索", tint = Color.White)
                                }
                                Box {
                                    IconButton(onClick = { searchHistory = MovieLibrary.searchHistory(this@MovieHomeActivity); showSearchHistory = true }, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.History, "搜索历史", tint = Color.White)
                                    }
                                    DropdownMenu(expanded = showSearchHistory, onDismissRequest = { showSearchHistory = false }) {
                                        searchHistory.forEach { value -> DropdownMenuItem(text = { Text(value, maxLines = 1) }, onClick = { query = value; showSearchHistory = false; load(value) }) }
                                        if (searchHistory.isNotEmpty()) DropdownMenuItem(text = { Text("清空搜索历史") }, onClick = { MovieLibrary.clearSearchHistory(this@MovieHomeActivity); searchHistory = emptyList() })
                                        if (searchHistory.isEmpty()) DropdownMenuItem(text = { Text("暂无搜索历史") }, onClick = { showSearchHistory = false })
                                    }
                                }
                                Box {
                                    IconButton(
                                        onClick = {
                                            sources = MovieSources.load(this@MovieHomeActivity).filter { it.enabled && it.available != false }
                                            selected = MovieSources.selected(this@MovieHomeActivity, sources)
                                            showSources = true
                                        },
                                        modifier = Modifier.size(48.dp)
                                    ) { Icon(Icons.Default.MoreVert, "选择影视接口源", tint = Color.White) }
                                    DropdownMenu(expanded = showSources, onDismissRequest = { showSources = false }) {
                                        sources.forEach { source ->
                                            DropdownMenuItem(
                                                text = { Text(source.name) },
                                                leadingIcon = { RadioButton(selected?.id == source.id, onClick = null) },
                                                onClick = {
                                                    MovieSources.select(this@MovieHomeActivity, source.id)
                                                    selected = source
                                                    showSources = false
                                                }
                                            )
                                        }
                                        if (sources.isEmpty()) DropdownMenuItem(
                                            text = { Text("管理接口源") },
                                            onClick = {
                                                showSources = false
                                                startActivity(Intent(this@MovieHomeActivity, MovieSettingsActivity::class.java))
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    },
                    bottomBar = {
                        OmniBottomNavigation(
                            listOf(
                                OmniNavigationItem("播放", OmniNavigationIcons.Play, tab == MovieTab.Browse) { load(query.trim()) },
                                OmniNavigationItem("任务", OmniNavigationIcons.Tasks, tab == MovieTab.Tasks) { showLibrary(MovieTab.Tasks) },
                                OmniNavigationItem("收藏", OmniNavigationIcons.Favorites, tab == MovieTab.Favorites) { showLibrary(MovieTab.Favorites) },
                                OmniNavigationItem("历史", OmniNavigationIcons.History, tab == MovieTab.History) { showLibrary(MovieTab.History) }
                            )
                        )
                    }
                ) { insets ->
                    when {
                        tab == MovieTab.Browse && busy -> Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        tab == MovieTab.Browse && error.isNotBlank() -> Column(
                            Modifier.fillMaxSize().padding(insets).padding(horizontal = 24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { load(query.trim()) }) { Text(if (query.isBlank()) "刷新推荐" else "重新搜索") }
                            TextButton(onClick = { showSources = true }) { Text("切换接口源") }
                        }
                        else -> LazyColumn(
                            Modifier.fillMaxSize().padding(insets),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            if (tab == MovieTab.Tasks) {
                                item(key = "movie-task-actions") {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        TextButton(onClick = { showTrash = !showTrash }) { Text(if (showTrash) "下载任务" else "回收站 (${downloadTrash.size})") }
                                        if (showTrash && downloadTrash.isNotEmpty()) TextButton(onClick = {
                                            MediaDownloadGatewayRegistry.emptyTrash(this@MovieHomeActivity, "movie")
                                            downloadTrash = emptyList()
                                        }) { Text("清空回收站") }
                                    }
                                }
                                val visibleTasks = if (showTrash) downloadTrash else downloadTasks
                                item(key = "movie-task-bulk-actions") {
                                    com.omniplayer.core.ui.ManagementSelectionActions(
                                        selectedCount = selectedIds.size,
                                        onSelectAll = { selectedIds = visibleTasks.map { it.id }.toSet() },
                                        onClearSelection = { selectedIds = emptySet() },
                                        onDeleteSelected = { deleteTaskFiles = true; requestTaskDelete(selectedIds) },
                                        onClearAll = {
                                            deleteTaskFiles = false
                                            requestTaskDelete(visibleTasks.map { it.id }.toSet())
                                        }
                                    )
                                }
                                items(visibleTasks, key = { "task-${it.id}" }) { task ->
                                    val progress = if (task.total > 0L) task.progress / 100f else 0f
                                    Card(Modifier.fillMaxWidth()) {
                                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Checkbox(task.id in selectedIds, { checked -> selectedIds = if (checked) selectedIds + task.id else selectedIds - task.id })
                                                Text(task.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (task.total > 0L) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
                                            val transfer = "${formatMovieBytes(task.bytes)}${if (task.total > 0L) "/${formatMovieBytes(task.total)}" else ""} · ${formatMovieBytes(task.speed)}/s · ${task.progress}% · ${task.status.movieTaskStatus()}"
                                            Text(transfer, Modifier.fillMaxWidth().padding(start = 56.dp, top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                Spacer(Modifier.weight(1f))
                                                if (showTrash) {
                                                    IconButton(onClick = { MediaDownloadGatewayRegistry.restore(this@MovieHomeActivity, task.id) }) { Icon(Icons.Default.Restore, "恢复") }
                                                    IconButton(onClick = { requestTaskDelete(setOf(task.id)) }) { Icon(Icons.Default.DeleteForever, "永久删除") }
                                                } else {
                                                    val active = task.status == "downloading" || task.status == "queued"
                                                    IconButton(onClick = { if (active) MediaDownloadGatewayRegistry.pause(this@MovieHomeActivity, task.id) else MediaDownloadGatewayRegistry.resume(this@MovieHomeActivity, task.id) }, enabled = task.status != "completed") {
                                                        Icon(Icons.Default.Download, if (active) "暂停下载" else "开始或继续下载", tint = if (active) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface)
                                                    }
                                                    IconButton(onClick = { MediaDownloadGatewayRegistry.open(this@MovieHomeActivity, task.id) }) { Icon(Icons.Default.PlayArrow, "播放") }
                                                    IconButton(onClick = { requestTaskDelete(setOf(task.id)) }) { Icon(Icons.Default.Delete, "删除") }
                                                }
                                            }
                                        }
                                    }
                                }
                                if (visibleTasks.isEmpty()) item { Text(if (showTrash) "回收站为空" else "暂无下载任务", Modifier.padding(20.dp), color = Color(0xFF78909C)) }
                            }
                            if (tab == MovieTab.Browse) item(key = "movie-feed-label") {
                                Text(
                                    if (query.isBlank()) "${selected?.name ?: "接口源"} · 实时推荐" else "搜索结果 · ${selected?.name ?: "接口源"}",
                                    Modifier.padding(start = 4.dp, bottom = 2.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color(0xFF607D8B)
                                )
                            }
                            if (tab == MovieTab.History) item(key = "movie-history-kind") {
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    MovieHistoryKind.entries.forEachIndexed { index, kind ->
                                        SegmentedButton(
                                            selected = historyKind == kind,
                                            onClick = { historyKind = kind; showLibrary(MovieTab.History) },
                                            shape = SegmentedButtonDefaults.itemShape(index, MovieHistoryKind.entries.size)
                                        ) { Text(kind.label) }
                                    }
                                }
                            }
                            if (tab == MovieTab.Favorites || tab == MovieTab.History) item(key = "movie-library-actions") {
                                com.omniplayer.core.ui.ManagementSelectionActions(
                                    selectedCount = selectedIds.size,
                                    onSelectAll = { selectedIds = rows.map { it.recordKey }.toSet() },
                                    onClearSelection = { selectedIds = emptySet() },
                                    onDeleteSelected = {
                                        val listKey = if (tab == MovieTab.Favorites) MovieLibrary.FAVORITES_KEY else historyKind.key
                                        selectedIds.forEach { MovieLibrary.remove(this@MovieHomeActivity, listKey, it) }
                                        selectedIds = emptySet()
                                        showLibrary(tab)
                                    },
                                    onClearAll = {
                                        val listKey = if (tab == MovieTab.Favorites) MovieLibrary.FAVORITES_KEY else historyKind.key
                                        val label = if (tab == MovieTab.Favorites) "收藏" else "${historyKind.label}历史"
                                        android.app.AlertDialog.Builder(this@MovieHomeActivity)
                                            .setTitle("清空$label？")
                                            .setMessage("此操作会删除当前列表中的全部记录。")
                                            .setPositiveButton("清空") { _, _ -> MovieLibrary.clear(this@MovieHomeActivity, listKey); showLibrary(tab) }
                                            .setNegativeButton("取消", null)
                                            .show()
                                    }
                                )
                            }
                            if (tab == MovieTab.Browse) {
                                items(rows.chunked(3), key = { group -> group.firstOrNull()?.let { "${it.sourceUrl}-${it.id}" } ?: "empty-movie-row" }) { group ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                                        group.forEach { movie ->
                                            MoviePosterCard(movie, Modifier.weight(1f)) {
                                                scope.launch {
                                                    val detailed = withContext(Dispatchers.IO) {
                                                        runCatching { MovieCatalog.details(movie, this@MovieHomeActivity) }.getOrDefault(movie)
                                                    }
                                                    open(detailed)
                                                }
                                            }
                                        }
                                        repeat(3 - group.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            } else {
                                items(rows, key = { "${it.sourceUrl}-${it.id}" }) { movie ->
                                    val subtitle = when {
                                        movie.playUrls.isNotEmpty() -> "${movie.sourceName} · ${movie.playUrls.size} 集"
                                        tab == MovieTab.History && movie.durationMs > 0 -> "${movie.sourceName} · ${movie.positionMs.formatMovieTime()} / ${movie.durationMs.formatMovieTime()}"
                                        else -> movie.sourceName
                                    }
                                    ListItem(
                                        headlineContent = { Text(movie.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        supportingContent = { Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        leadingContent = { Checkbox(movie.recordKey in selectedIds, { checked -> selectedIds = if (checked) selectedIds + movie.recordKey else selectedIds - movie.recordKey }) },
                                        trailingContent = {
                                            Row {
                                                IconButton(onClick = {
                                                    val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(movie.title, movie.sourceUrl))
                                                    android.widget.Toast.makeText(this@MovieHomeActivity, "已复制", android.widget.Toast.LENGTH_SHORT).show()
                                                }) { Icon(Icons.Default.ContentCopy, "复制") }
                                                IconButton(onClick = {
                                                    val key = if (tab == MovieTab.Favorites) MovieLibrary.FAVORITES_KEY else historyKind.key
                                                    MovieLibrary.remove(this@MovieHomeActivity, key, movie.recordKey)
                                                    showLibrary(tab)
                                                }) { Icon(Icons.Default.Delete, "删除") }
                                            }
                                        },
                                        modifier = Modifier.clickable {
                                            if (tab == MovieTab.History && historyKind != MovieHistoryKind.Search) play(
                                                movie.sourceUrl, movie.title, movie.sourceName, movie.poster,
                                                headers = movie.headers.ifEmpty { movie.provider?.headers.orEmpty() },
                                                positionMs = movie.positionMs,
                                                recordId = movie.id,
                                                provider = movie.provider
                                            ) else if (tab == MovieTab.History) {
                                                query = movie.title
                                                load(movie.title)
                                            } else scope.launch {
                                                val detailed = withContext(Dispatchers.IO) {
                                                    runCatching { MovieCatalog.details(movie, this@MovieHomeActivity) }.getOrDefault(movie)
                                                }
                                                open(detailed)
                                            }
                                        }
                                    )
                                }
                            }
                            if (rows.isEmpty()) item { Text("暂无记录", Modifier.padding(20.dp), color = Color(0xFF78909C)) }
                        }
                    }
                }
                if (confirmTaskDelete) AlertDialog(
                    onDismissRequest = { confirmTaskDelete = false },
                    title = { Text(if (showTrash) "永久删除所选 ${selectedIds.size} 项？" else "删除所选 ${selectedIds.size} 项？") },
                    text = {
                        if (showTrash) Text("将永久删除回收站中的下载文件。")
                        else Column {
                            Text("勾选后永久删除下载文件及任务专属文件夹；不勾选时，已完成任务移入回收站并保留文件。")
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(deleteTaskFiles, { deleteTaskFiles = it })
                                Text("同时删除本机下载文件")
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = {
                        selectedIds.forEach { id ->
                            if (showTrash) MediaDownloadGatewayRegistry.purge(this@MovieHomeActivity, id)
                            else MediaDownloadGatewayRegistry.delete(this@MovieHomeActivity, id, deleteTaskFiles)
                        }
                        selectedIds = emptySet()
                        confirmTaskDelete = false
                        downloadTasks = MediaDownloadGatewayRegistry.tasks(this@MovieHomeActivity, "movie")
                        downloadTrash = MediaDownloadGatewayRegistry.trash(this@MovieHomeActivity, "movie")
                    }) { Text("确认删除") } },
                    dismissButton = { TextButton(onClick = { confirmTaskDelete = false }) { Text("取消") } }
                )
            }
        }
    }

    private fun open(movie: MovieItem) {
        val episodes = MovieCatalog.episodes(movie)
        if (episodes.isEmpty()) {
            android.widget.Toast.makeText(this, "当前源没有可播放线路", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(movie.title)
            .setItems((episodes.map { "${it.first} · ${it.second.substringBefore('|')}" } + "\u52a0\u5165\u7247\u5355").toTypedArray()) { _, index ->
                if (index == episodes.size) {
                    MovieLibrary.addToPlaylist(this, MovieRecord(movie.id, movie.title, movie.sourceUrl, movie.sourceName, movie.poster, provider = movie.provider))
                    return@setItems
                }
                val episode = episodes[index].second
                val title = episode.substringBefore('|')
                val media = episode.substringAfter('|')
                lifecycleScope.launch {
                    val resolved = withContext(Dispatchers.IO) { MovieCatalog.resolveEpisode(movie, episodes[index].first, media, this@MovieHomeActivity) }
                    if (!resolved.url.startsWith("http://", true) && !resolved.url.startsWith("https://", true)) {
                        android.widget.Toast.makeText(this@MovieHomeActivity, "当前接口没有解析出可播放地址，请切换其他接口源或线路", android.widget.Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    play(resolved.url, "$title · ${movie.title}", movie.sourceName, movie.poster, movie.title, resolved.headers, recordId = movie.id, provider = movie.provider)
                }
            }
            .setPositiveButton("下载第一集") { _, _ ->
                val first = episodes.first().second
                val episodeTitle = first.substringBefore('|')
                val mediaUrl = first.substringAfter('|')
                lifecycleScope.launch {
                    val resolved = withContext(Dispatchers.IO) {
                        MovieCatalog.resolveEpisode(movie, episodes.first().first, mediaUrl, this@MovieHomeActivity)
                    }
                    val queued = MediaDownloadGatewayRegistry.enqueue(
                        this@MovieHomeActivity,
                        MediaDownloadRequest(
                            id = "${movie.id}:${episodeTitle}",
                            title = "$episodeTitle · ${movie.title}",
                            url = resolved.url,
                            sourceName = movie.sourceName,
                            group = "movie",
                            headers = resolved.headers
                        )
                    )
                    android.widget.Toast.makeText(this@MovieHomeActivity, if (queued) "已加入影视下载任务" else "当前 App 未配置下载服务", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("收藏") { _, _ -> MovieLibrary.addFavorite(this, MovieRecord(movie.id, movie.title, movie.sourceUrl, movie.sourceName, movie.poster, provider = movie.provider)) }
            .setNegativeButton("加入片单") { _, _ -> MovieLibrary.addToPlaylist(this, MovieRecord(movie.id, movie.title, movie.sourceUrl, movie.sourceName, movie.poster, provider = movie.provider)) }
            .show()
    }

    private fun play(
        url: String,
        title: String,
        source: String,
        poster: String,
        seriesTitle: String = "",
        headers: Map<String, String> = emptyMap(),
        positionMs: Long = 0L,
        recordId: String = "$seriesTitle:$title",
        provider: MovieApiProvider? = null
    ) {
        if (PlaybackGatewayRegistry.play(this, PlaybackRequest(url, title, seriesTitle, source, "movie-cms", poster, headers, positionMs))) {
            MovieLibrary.addHistory(this, MovieRecord(recordId, title, url, source, poster, positionMs, provider = provider, headers = headers))
        } else {
            android.widget.Toast.makeText(this, "当前 App 未配置播放器", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun MoviePosterCard(movie: MovieItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, key1 = movie.poster) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                (URL(movie.poster).openConnection() as java.net.HttpURLConnection).run {
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("User-Agent", "OmniPlayer/1.0")
                    inputStream.use(BitmapFactory::decodeStream)
                }
            }.getOrNull()
        }
    }
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column {
            if (bitmap != null) {
                Image(
                    bitmap!!.asImageBitmap(),
                    contentDescription = movie.title,
                    modifier = Modifier.fillMaxWidth().aspectRatio(0.68f),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(0.68f).background(Color(0xFFDCE8E9)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("影视海报", color = Color(0xFF78909C), style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(
                movie.title,
                Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 8.dp, vertical = 7.dp),
                maxLines = 2,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

private fun Long.formatMovieTime(): String {
    val seconds = (this / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

private fun formatMovieBytes(value: Long): String {
    if (value < 1024L) return "${value.coerceAtLeast(0)} B"
    val units = listOf("KB", "MB", "GB", "TB")
    var amount = value.toDouble()
    var unit = -1
    while (amount >= 1024.0 && unit < units.lastIndex) { amount /= 1024.0; unit++ }
    val formatted = String.format(java.util.Locale.US, "%.1f", amount).removeSuffix(".0")
    return "$formatted ${units[unit]}"
}

private fun String.movieTaskStatus(): String = when {
    startsWith("failed:") -> "失败：${substringAfter(':').trim()}"
    startsWith("delete-failed:") -> "删除失败：${substringAfter(':').trim()}"
    this == "downloading" -> "下载中"
    this == "queued" -> "排队中"
    this == "paused" -> "已暂停"
    this == "completed" -> "已完成"
    this == "deleting" -> "正在删除"
    else -> this
}
