package com.omniplayer.movie

import com.omniplayer.core.AppTheme
import com.omniplayer.core.ui.CachedRemoteImage
import com.omniplayer.core.ui.useDarkSystemBarIconsOnEdgeToEdge

import android.content.Intent
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material3.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.media.MediaDownloadTask
import com.omniplayer.core.media.MediaDownloadRequest
import com.omniplayer.core.ui.OmniBottomNavigation
import com.omniplayer.core.ui.OmniNavigationIcons
import com.omniplayer.core.ui.OmniNavigationItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import androidx.lifecycle.repeatOnLifecycle

private enum class MovieTab { Browse, Tasks, Favorites, History }
private enum class MovieHistoryKind(val label: String, val key: String) {
    Search("搜索", MovieLibrary.SEARCH_RECORDS_KEY),
    Playback("播放", MovieLibrary.HISTORY_KEY),
    Download("下载", MovieLibrary.DOWNLOAD_RECORDS_KEY)
}

class MovieHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MovieMediaDownloadGateway.install()
        useDarkSystemBarIconsOnEdgeToEdge()
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79))) {
                var sources by remember { mutableStateOf(MovieSources.load(this@MovieHomeActivity).filter { it.enabled && it.available != false }) }
                var selected by remember { mutableStateOf(MovieSources.selected(this@MovieHomeActivity, sources)) }
                var query by remember { mutableStateOf("") }
                var rows by remember { mutableStateOf(emptyList<MovieItem>()) }
                var browseRows by remember { mutableStateOf(emptyList<MovieItem>()) }
                var browseCacheKey by remember { mutableStateOf<Pair<String, String>?>(null) }
                var busy by remember { mutableStateOf(false) }
                var browseJob by remember { mutableStateOf<Job?>(null) }
                var libraryRevision by remember { mutableIntStateOf(0) }
                var error by remember { mutableStateOf("") }
                var tab by remember { mutableStateOf(MovieTab.Browse) }
                var historyKind by remember { mutableStateOf(MovieHistoryKind.Playback) }
                var showSources by remember { mutableStateOf(false) }
                var showSearchHistory by remember { mutableStateOf(false) }
                var searchHistory by remember { mutableStateOf(MovieLibrary.searchHistory(this@MovieHomeActivity)) }
                var downloadTasks by remember { mutableStateOf(emptyList<MediaDownloadTask>()) }
                var downloadTrash by remember { mutableStateOf(emptyList<MediaDownloadTask>()) }
                var favoriteKeys by remember { mutableStateOf(MovieLibrary.favorites(this@MovieHomeActivity).map { it.recordKey }.toSet()) }
                var taskSort by remember { mutableStateOf("\u4e0b\u8f7d\u65f6\u95f4") }
                var taskDescending by remember { mutableStateOf(true) }
                var showTrash by remember { mutableStateOf(false) }
                var selectedIds by remember { mutableStateOf(emptySet<String>()) }
                var confirmTaskDelete by remember { mutableStateOf(false) }
                var deleteTaskFiles by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                val lifecycleOwner = LocalLifecycleOwner.current
                val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
                val moviePosterColumns = when {
                    screenWidthDp < 360 -> 2
                    screenWidthDp >= 700 -> 4
                    else -> 3
                }

                fun requestTaskDelete(ids: Set<String>) {
                    selectedIds = ids
                    confirmTaskDelete = ids.isNotEmpty()
                }

                fun refreshFavoriteKeys() {
                    favoriteKeys = MovieLibrary.favorites(this@MovieHomeActivity).map { it.recordKey }.toSet()
                }

                fun toggleFavorite(movie: MovieItem) {
                    val record = MovieRecord(movie.id, movie.title, movie.sourceUrl, movie.sourceName, movie.poster, provider = movie.provider)
                    val existing = MovieLibrary.favorites(this@MovieHomeActivity).firstOrNull { it.recordKey == record.recordKey }
                    if (existing == null) MovieLibrary.addFavorite(this@MovieHomeActivity, record)
                    else MovieLibrary.remove(this@MovieHomeActivity, MovieLibrary.FAVORITES_KEY, existing.recordKey)
                    refreshFavoriteKeys()
                }

                fun load(keyword: String = "", forceRefresh: Boolean = false) {
                    browseJob?.cancel()
                    if (keyword.isNotBlank()) {
                        MovieLibrary.recordSearch(this@MovieHomeActivity, keyword)
                        searchHistory = MovieLibrary.searchHistory(this@MovieHomeActivity)
                    }
                    val source = selected ?: run {
                        browseRows = emptyList()
                        browseCacheKey = null
                        busy = false
                        error = "\u8bf7\u5148\u5728\u5f71\u64ad\u8bbe\u7f6e\u4e2d\u6dfb\u52a0\u5e76\u542f\u7528\u63a5\u53e3\u6e90"
                        return
                    }
                    val requestKey = source.id to keyword
                    val cachedFeed = if (keyword.isBlank()) MovieHomeFeedCache.get(source) else null
                    val previousRows = when {
                        browseCacheKey == requestKey -> browseRows
                        cachedFeed != null -> cachedFeed.rows
                        else -> emptyList()
                    }
                    val hasMatchingCachedRows = browseCacheKey == requestKey || cachedFeed != null
                    if (cachedFeed != null && browseCacheKey != requestKey) {
                        browseRows = cachedFeed.rows
                        browseCacheKey = requestKey
                        error = cachedFeed.error
                    }
                    if (!hasMatchingCachedRows) {
                        browseRows = emptyList()
                        browseCacheKey = null
                    }
                    if (hasMatchingCachedRows && !forceRefresh) {
                        busy = false
                        tab = MovieTab.Browse
                        return
                    }
                    busy = true
                    if (forceRefresh || !hasMatchingCachedRows) error = ""
                    tab = MovieTab.Browse
                    browseJob = scope.launch {
                        val result = runCatching { withContext(Dispatchers.IO) { MovieCatalog.fetch(source, keyword, this@MovieHomeActivity) } }
                        result.onSuccess { found ->
                            val emptyMessage = when {
                                found.isNotEmpty() -> ""
                                keyword.isBlank() -> "${source.name} \u6682\u65e0\u63a8\u8350\u5185\u5bb9\uff0c\u8bd5\u8bd5\u641c\u7d22\u6216\u5207\u6362\u63a5\u53e3\u6e90"
                                else -> "\u6ca1\u6709\u627e\u5230\u76f8\u5173\u5f71\u89c6\u8d44\u6e90\uff0c\u8bd5\u8bd5\u66f4\u6362\u5173\u952e\u8bcd\u6216\u63a5\u53e3\u6e90"
                            }
                            browseRows = found
                            browseCacheKey = requestKey
                            error = emptyMessage
                            if (keyword.isBlank()) MovieHomeFeedCache.put(source, MovieHomeFeedSnapshot(found, emptyMessage))
                        }.onFailure {
                            if (it is CancellationException) throw it
                            browseRows = previousRows
                            browseCacheKey = requestKey
                            error = "${source.name} \u52a0\u8f7d\u5931\u8d25\uff1a${it.localizedMessage ?: "\u8bf7\u68c0\u67e5\u7f51\u7edc"}"
                            if (keyword.isBlank()) MovieHomeFeedCache.put(source, MovieHomeFeedSnapshot(previousRows, error))
                        }
                        busy = false
                    }
                }

                fun historyRecords(kind: MovieHistoryKind = historyKind): List<MovieRecord> = when (kind) {
                    MovieHistoryKind.Search -> MovieLibrary.searchRecords(this@MovieHomeActivity)
                    MovieHistoryKind.Playback -> MovieLibrary.history(this@MovieHomeActivity)
                    MovieHistoryKind.Download -> MovieLibrary.downloadRecords(this@MovieHomeActivity)
                }

                fun showLibrary(target: MovieTab) {
                    if (target != tab) rows = emptyList()
                    tab = target
                    libraryRevision++
                    selectedIds = emptySet()
                    error = ""
                    when (target) {
                        MovieTab.Browse -> {
                            val requestedKey = selected?.let { it.id to query.trim() }
                            if (requestedKey == null || browseCacheKey != requestedKey || browseRows.isEmpty()) {
                                load(query.trim())
                            }
                        }
                        MovieTab.Tasks, MovieTab.Favorites, MovieTab.History -> Unit
                    }
                }

                val visibleMovieTasks = if (showTrash) downloadTrash else downloadTasks
                val sortedMovieTasks = remember(visibleMovieTasks, taskSort, taskDescending) {
                    val displayTasks = visibleMovieTasks.map { task ->
                        task.copy(title = MovieTaskDisplayPolicy.cleanStoredTitle(task.title))
                    }
                    val comparator = when (taskSort) {
                        "\u6587\u4ef6\u540d\u79f0" -> compareBy<MediaDownloadTask> { it.title.lowercase() }
                        "\u6587\u4ef6\u5927\u5c0f" -> compareBy { it.total }
                        "\u4e0b\u8f7d\u901f\u5ea6" -> compareBy { it.speed }
                        else -> compareBy { it.createdAt }
                    }.thenBy { it.id }
                    com.omniplayer.core.ui.SharedSortPolicy.sort(displayTasks, comparator, taskDescending)
                }

                LaunchedEffect(Unit) {
                    withContext(Dispatchers.IO) { MediaDownloadGatewayRegistry.resumePending(this@MovieHomeActivity, "movie") }
                }

                BackHandler(enabled = tab != MovieTab.Browse) { showLibrary(MovieTab.Browse) }
                LaunchedEffect(tab, historyKind, libraryRevision) {
                    val activeTab = tab
                    val activeHistoryKind = historyKind
                    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        searchHistory = withContext(Dispatchers.IO) { MovieLibrary.searchHistory(this@MovieHomeActivity) }
                        when (activeTab) {
                            MovieTab.Tasks -> while (true) {
                                val (tasks, trash) = withContext(Dispatchers.IO) {
                                    MediaDownloadGatewayRegistry.tasks(this@MovieHomeActivity, "movie") to
                                        MediaDownloadGatewayRegistry.trash(this@MovieHomeActivity, "movie")
                                }
                                downloadTasks = tasks
                                downloadTrash = trash
                                kotlinx.coroutines.delay(1_000L)
                            }
                            MovieTab.Favorites -> rows = withContext(Dispatchers.IO) {
                                MovieLibrary.favorites(this@MovieHomeActivity).map { it.toMovieItem() }
                            }
                            MovieTab.History -> rows = withContext(Dispatchers.IO) {
                                historyRecords(activeHistoryKind).map { it.toMovieItem() }
                            }
                            MovieTab.Browse -> Unit
                        }
                    }
                }

                LaunchedEffect(selected?.id) {
                    load(query.trim())
                }

                Scaffold(
                    modifier = Modifier.safeDrawingPadding(),
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        Column {
                            Row(
                                Modifier.fillMaxWidth().height(56.dp).background(MaterialTheme.colorScheme.background).padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { if (tab == MovieTab.Browse) finish() else showLibrary(MovieTab.Browse) }) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回")
                                }
                                Text("影视播放", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                IconButton(onClick = { startActivity(Intent(this@MovieHomeActivity, MovieSettingsActivity::class.java)) }) {
                                    Icon(Icons.Default.Settings, "影播设置")
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    modifier = Modifier.weight(1f).heightIn(min = 58.dp),
                                    singleLine = true,
                                    placeholder = { Text("搜索影片名称") },
                                    shape = RoundedCornerShape(18.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                        focusedContainerColor = MaterialTheme.colorScheme.surface
                                    ),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { load(query.trim(), forceRefresh = true) })
                                )
                                IconButton(onClick = { load(query.trim(), forceRefresh = true) }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Default.Search, "\u641c\u7d22", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Box {
                                    IconButton(onClick = { searchHistory = MovieLibrary.searchHistory(this@MovieHomeActivity); showSearchHistory = true }, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.History, "搜索历史", tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                    ) { Icon(Icons.Default.MoreVert, "选择影视接口源", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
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
                                OmniNavigationItem("播放", OmniNavigationIcons.Play, tab == MovieTab.Browse) { showLibrary(MovieTab.Browse) },
                                OmniNavigationItem("任务", OmniNavigationIcons.Tasks, tab == MovieTab.Tasks) { showLibrary(MovieTab.Tasks) },
                                OmniNavigationItem("收藏", OmniNavigationIcons.Favorites, tab == MovieTab.Favorites) { showLibrary(MovieTab.Favorites) },
                                OmniNavigationItem("历史", OmniNavigationIcons.History, tab == MovieTab.History) { showLibrary(MovieTab.History) }
                            )
                        )
                    }
                ) { insets ->
                    when {
                        tab == MovieTab.Browse && busy && browseRows.isEmpty() -> Column(
                            Modifier.fillMaxSize().padding(insets),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(if (query.isBlank()) "正在加载影视内容…" else "正在搜索影视资源…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        tab == MovieTab.Browse && error.isNotBlank() && browseRows.isEmpty() -> Column(
                            Modifier.fillMaxSize().padding(insets).padding(horizontal = 24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { load(query.trim(), forceRefresh = true) }) { Text(if (query.isBlank()) "刷新推荐" else "重新搜索") }
                            TextButton(onClick = { showSources = true }) { Text("切换接口源") }
                        }
                        else -> LazyColumn(
                            Modifier.fillMaxSize().padding(insets),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            if (tab == MovieTab.Tasks) {
                                item(key = "movie-task-actions") {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        com.omniplayer.core.ui.ManagementSelectionActions(
                                            modifier = Modifier.weight(1f),
                                            selectedCount = selectedIds.size,
                                            onSelectAll = { selectedIds = sortedMovieTasks.map { it.id }.toSet() },
                                            onClearSelection = { selectedIds = emptySet() },
                                            onDeleteSelected = { deleteTaskFiles = false; requestTaskDelete(selectedIds) },
                                            onClearAll = {
                                                deleteTaskFiles = false
                                                requestTaskDelete(sortedMovieTasks.map { it.id }.toSet())
                                            }
                                        )
                                        com.omniplayer.core.ui.SharedSortMenu(
                                            options = listOf("\u6587\u4ef6\u540d\u79f0", "\u6587\u4ef6\u5927\u5c0f", "\u4e0b\u8f7d\u65f6\u95f4", "\u4e0b\u8f7d\u901f\u5ea6"),
                                            selected = taskSort,
                                            descending = taskDescending,
                                            descriptionPrefix = "\u4efb\u52a1\u6392\u5e8f\uff1a",
                                            onSelect = { field, descending -> taskSort = field; taskDescending = descending }
                                        )
                                        TextButton(onClick = { showTrash = !showTrash }) { Text(if (showTrash) "任务" else "回收站 (${downloadTrash.size})") }
                                        if (showTrash && downloadTrash.isNotEmpty()) TextButton(onClick = {
                                            MediaDownloadGatewayRegistry.emptyTrash(this@MovieHomeActivity, "movie")
                                            downloadTrash = emptyList()
                                        }) { Text("清空回收站") }
                                    }
                                }
                                items(sortedMovieTasks, key = { "task-${it.id}" }) { task ->
                                    com.omniplayer.core.ui.DownloadTaskCard(
                                        task = task,
                                        selected = task.id in selectedIds,
                                        inTrash = showTrash,
                                        onSelected = { checked -> selectedIds = if (checked) selectedIds + task.id else selectedIds - task.id },
                                        onPauseResume = {
                                            if (task.status in setOf("downloading", "queued")) MediaDownloadGatewayRegistry.pause(this@MovieHomeActivity, "movie", task.id)
                                            else MediaDownloadGatewayRegistry.resume(this@MovieHomeActivity, "movie", task.id)
                                        },
                                        onOpen = { MediaDownloadGatewayRegistry.open(this@MovieHomeActivity, "movie", task.id) },
                                        onDelete = { deleteTaskFiles = false; requestTaskDelete(setOf(task.id)) },
                                        onRestore = { MediaDownloadGatewayRegistry.restore(this@MovieHomeActivity, "movie", task.id) },
                                        onPurge = { requestTaskDelete(setOf(task.id)) },
                                        onClick = {
                                            if (!showTrash) {
                                                selectedIds = if (task.id in selectedIds) selectedIds - task.id else selectedIds + task.id
                                            }
                                        }
                                    )
                                }
                                if (sortedMovieTasks.isEmpty()) item { Text(if (showTrash) "回收站为空" else "暂无下载任务", Modifier.padding(20.dp), color = Color(0xFF78909C)) }
                            }
                            if (tab == MovieTab.Browse) item(key = "movie-feed-label") {
                                Text(
                                    if (query.isBlank()) "${selected?.name ?: "接口源"} · 实时推荐" else "搜索结果 · ${selected?.name ?: "接口源"}",
                                    Modifier.padding(start = 4.dp, bottom = 2.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color(0xFF607D8B)
                                )
                            }
                            if (tab == MovieTab.Browse && busy && browseRows.isNotEmpty()) item(key = "movie-search-progress") {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text(if (query.isBlank()) "正在刷新影视内容…" else "正在搜索影视资源…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (tab == MovieTab.Browse && error.isNotBlank() && browseRows.isNotEmpty()) item(key = "movie-feed-error") {
                                Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 4.dp))
                            }
                            if (tab == MovieTab.Browse && !busy && error.isBlank() && browseRows.isEmpty()) item(key = "movie-search-empty-state") {
                                Text(
                                    "\u8f93\u5165\u5173\u952e\u8bcd\u5e76\u70b9\u51fb\u641c\u7d22",
                                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                            if (tab == MovieTab.History) item(key = "movie-history-kind") {
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    MovieHistoryKind.entries.forEachIndexed { index, kind ->
                                        SegmentedButton(
                                            selected = historyKind == kind,
                                            onClick = { if (historyKind != kind) rows = emptyList(); historyKind = kind; showLibrary(MovieTab.History) },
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
                                        if (tab == MovieTab.Favorites) refreshFavoriteKeys()
                                        showLibrary(tab)
                                    },
                                    onClearAll = {
                                        val listKey = if (tab == MovieTab.Favorites) MovieLibrary.FAVORITES_KEY else historyKind.key
                                        val label = if (tab == MovieTab.Favorites) "收藏" else "${historyKind.label}历史"
                                        android.app.AlertDialog.Builder(this@MovieHomeActivity)
                                            .setTitle("清空$label？")
                                            .setMessage("此操作会删除当前列表中的全部记录。")
                                            .setPositiveButton("清空") { _, _ ->
                                                MovieLibrary.clear(this@MovieHomeActivity, listKey)
                                                if (tab == MovieTab.Favorites) refreshFavoriteKeys()
                                                showLibrary(tab)
                                            }
                                            .setNegativeButton("取消", null)
                                            .show()
                                    }
                                )
                            }
                            if (tab == MovieTab.Browse) {
                                items(browseRows.chunked(moviePosterColumns), key = { group -> group.firstOrNull()?.let { "${it.sourceUrl}-${it.id}" } ?: "empty-movie-row" }) { group ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                                        group.forEach { movie ->
                                            MoviePosterCard(
                                                movie,
                                                Modifier.weight(1f),
                                                isFavorite = movie.recordKey in favoriteKeys,
                                                onFavorite = { toggleFavorite(movie) }
                                            ) {
                                                scope.launch {
                                                    val detailed = withContext(Dispatchers.IO) {
                                                        runCatching { MovieCatalog.details(movie, this@MovieHomeActivity) }.getOrDefault(movie)
                                                    }
                                                    open(detailed) { favoriteKeys = MovieLibrary.favorites(this@MovieHomeActivity).map { it.recordKey }.toSet() }
                                                }
                                            }
                                        }
                                        repeat(moviePosterColumns - group.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            } else if (tab == MovieTab.Favorites || tab == MovieTab.History) {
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
                                                    if (tab == MovieTab.Favorites) refreshFavoriteKeys()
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
                                                open(detailed) { favoriteKeys = MovieLibrary.favorites(this@MovieHomeActivity).map { it.recordKey }.toSet() }
                                            }
                                        }
                                    )
                                }
                            }
                            if ((tab == MovieTab.Favorites || tab == MovieTab.History) && rows.isEmpty()) item { Text("暂无记录", Modifier.padding(20.dp), color = Color(0xFF78909C)) }
                        }
                    }
                }
                if (confirmTaskDelete) AlertDialog(
                    onDismissRequest = { confirmTaskDelete = false },
                    title = { Text(if (showTrash) "永久删除所选 ${selectedIds.size} 项？" else "删除所选 ${selectedIds.size} 项？") },
                    text = {
                        if (showTrash) Text("将永久删除回收站中的下载文件。")
                        else Column {
                            Text("勾选后永久删除下载文件及任务专属文件夹；不勾选时，任务移入回收站并保留已有文件。")
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(deleteTaskFiles, { deleteTaskFiles = it })
                                Text("同时删除本机下载文件")
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = {
                        selectedIds.forEach { id ->
                            if (showTrash) MediaDownloadGatewayRegistry.purge(this@MovieHomeActivity, "movie", id)
                            else MediaDownloadGatewayRegistry.delete(this@MovieHomeActivity, "movie", id, deleteTaskFiles)
                        }
                        selectedIds = emptySet()
                        confirmTaskDelete = false
                        libraryRevision++
                    }) { Text("确认删除") } },
                    dismissButton = { TextButton(onClick = { confirmTaskDelete = false }) { Text("取消") } }
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        val background = com.omniplayer.core.DisplaySettings.background(this).toArgb()
        window.decorView.setBackgroundColor(background)
        window.statusBarColor = background
        window.navigationBarColor = background
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
    }

    private fun open(movie: MovieItem, onFavoriteChanged: (() -> Unit)? = null) {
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
                            title = MovieTaskDisplayPolicy.title(episodeTitle, movie.title),
                            url = resolved.url,
                            sourceName = movie.sourceName,
                            group = "movie",
                            headers = resolved.headers
                        )
                    )
                    android.widget.Toast.makeText(this@MovieHomeActivity, if (queued) "已加入影视下载任务" else "当前 App 未配置下载服务", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton(if (MovieLibrary.favorites(this).any { it.recordKey == movie.recordKey }) "取消收藏" else "收藏") { _, _ ->
                val existing = MovieLibrary.favorites(this).firstOrNull { it.recordKey == movie.recordKey }
                if (existing == null) MovieLibrary.addFavorite(this, MovieRecord(movie.id, movie.title, movie.sourceUrl, movie.sourceName, movie.poster, provider = movie.provider))
                else MovieLibrary.remove(this, MovieLibrary.FAVORITES_KEY, existing.recordKey)
                onFavoriteChanged?.invoke()
            }
            .setNegativeButton("返回", null)
            .show()
            .also { dialog ->
                val screenWidth = resources.displayMetrics.widthPixels
                val horizontalMargin = (48 * resources.displayMetrics.density).toInt()
                val maxDialogWidth = (560 * resources.displayMetrics.density).toInt()
                dialog.window?.setLayout(minOf(screenWidth - horizontalMargin, maxDialogWidth), android.view.WindowManager.LayoutParams.WRAP_CONTENT)
            }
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
        MovieLibrary.addHistory(this, MovieRecord(recordId, title, url, source, poster, positionMs, provider = provider, headers = headers))
        startActivity(android.content.Intent(this, MoviePlayerActivity::class.java)
            .putExtra(MoviePlayerActivity.EXTRA_URL, url)
            .putExtra(MoviePlayerActivity.EXTRA_TITLE, title)
            .putExtra(MoviePlayerActivity.EXTRA_SOURCE_NAME, source)
            .putExtra(MoviePlayerActivity.EXTRA_POSTER, poster)
            .putExtra(MoviePlayerActivity.EXTRA_HEADERS, org.json.JSONObject(headers).toString())
            .putExtra(MoviePlayerActivity.EXTRA_POSITION, positionMs))
    }
}

@Composable
private fun MoviePosterCard(
    movie: MovieItem,
    modifier: Modifier = Modifier,
    isFavorite: Boolean,
    onFavorite: () -> Unit,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(0.68f)) {
                Box(Modifier.fillMaxSize().background(Color(0xFFDCE8E9)), contentAlignment = Alignment.Center) {
                    Text(movie.title.take(4), color = Color(0xFF78909C), style = MaterialTheme.typography.labelMedium)
                }
                CachedRemoteImage(movie.poster, movie.title, Modifier.fillMaxSize(), ContentScale.Crop, feature = "movie")
                IconButton(
                    onClick = onFavorite,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color.White.copy(alpha = 0.9f), CircleShape)
                ) {
                    Icon(
                        if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        if (isFavorite) "取消收藏 ${movie.title}" else "收藏 ${movie.title}",
                        tint = if (isFavorite) Color(0xFFE53935) else Color(0xFF455A64)
                    )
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
