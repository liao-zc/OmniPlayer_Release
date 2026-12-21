package com.omniplayer.network

import com.omniplayer.network.model.*
import com.omniplayer.core.AppTheme
import com.omniplayer.core.ui.CachedRemoteImage

import com.omniplayer.core.ui.OmniBottomNavigation
import com.omniplayer.core.ui.OmniNavigationItem
import com.omniplayer.core.ui.OmniNavigationIcons

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

private enum class NetworkTab { Browse, Playlist, Tasks, Favorites, History }

internal fun detailProviderSiteId(searchSite: NetworkSite, video: NetworkVideo): String =
    video.siteId.ifBlank { searchSite.id }

class NetworkHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NetworkMediaDownloadGateway.install()
        NetworkScriptLoader.preload(applicationContext)
        window.statusBarColor = android.graphics.Color.WHITE
        window.navigationBarColor = android.graphics.Color.WHITE
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79))) {
                var sites by remember { mutableStateOf(NetworkSites.load(this@NetworkHomeActivity).filter { it.enabled }.ifEmpty { NetworkSites.defaults }) }
                var selectedId by remember { mutableStateOf(NetworkSites.selected(this@NetworkHomeActivity)) }
                var query by remember { mutableStateOf("") }
                var videos by remember { mutableStateOf(emptyList<NetworkVideo>()) }
                var loading by remember { mutableStateOf(false) }
                var currentSearchPage by remember { mutableIntStateOf(1) }
                var hasNextSearchPage by remember { mutableStateOf(false) }
                var nextSearchPageUrl by remember { mutableStateOf("") }
                var error by remember { mutableStateOf("") }
                var tab by remember { mutableStateOf(NetworkTab.Browse) }
                var favorites by remember { mutableStateOf(NetworkLibrary.favorites(this@NetworkHomeActivity).map { it.url }.toSet()) }
                var showHistoryPicker by remember { mutableStateOf(false) }
                var showSearchActions by remember { mutableStateOf(false) }
                var showResultSortMenu by remember { mutableStateOf(false) }
                var resultSort by remember { mutableStateOf(NetworkResultSort.Relevance) }
                var listRefresh by remember { mutableIntStateOf(0) }
                var searchJob by remember { mutableStateOf<Job?>(null) }
                var activeSearchKey by remember { mutableStateOf("") }
                val browseCache = remember { android.util.LruCache<String, NetworkSearchPage>(8) }
                var managementRows by remember(tab) { mutableStateOf(emptyList<NetworkRecord>()) }
                var tasks by remember { mutableStateOf(emptyList<NetworkDownloadTask>()) }
                var trashTasks by remember { mutableStateOf(emptyList<NetworkDownloadTask>()) }
                val lifecycle = LocalLifecycleOwner.current.lifecycle
                val scope = rememberCoroutineScope()
                val site = sites.firstOrNull { it.id == selectedId } ?: sites.firstOrNull() ?: NetworkSites.defaults.first()
                val configuration = LocalConfiguration.current
                val screenWidthDp = configuration.screenWidthDp
                val landscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                val recommendationColumns = when {
                    screenWidthDp < 360 -> 2
                    landscape -> 5
                    screenWidthDp >= 700 -> 4
                    else -> 3
                }
                val effectiveResultSort = when (resultSort) {
                    NetworkResultSort.Newest -> resultSort.takeIf { NetworkSearchResultPolicy.hasPublishedAt(videos) }
                        ?: NetworkResultSort.Relevance
                    NetworkResultSort.Size -> resultSort.takeIf { NetworkSearchResultPolicy.hasSize(videos) }
                        ?: NetworkResultSort.Relevance
                    else -> resultSort
                }
                val orderedVideos = remember(videos, query, effectiveResultSort) {
                    val displayed = NetworkSearchResultPolicy.preferMainSeries(videos, query)
                    NetworkSearchResultPolicy.sort(displayed, query, effectiveResultSort)
                }

                fun loadPage(url: String, target: NetworkSite = site, page: Int = 1) {
                    val requestKey = "${target.id}|$url"
                    if (loading && activeSearchKey == requestKey) return
                    searchJob?.cancel()
                    activeSearchKey = requestKey
                    loading = true
                    error = ""
                    tab = NetworkTab.Browse
                    currentSearchPage = page.coerceAtLeast(1)
                    val cached = browseCache.get(requestKey)
                    videos = cached?.videos.orEmpty()
                    hasNextSearchPage = cached?.hasNext ?: false
                    nextSearchPageUrl = cached?.nextPageUrl.orEmpty()
                    searchJob = scope.launch {
                        val result = runCatching {
                            NetworkSearchAcceptance.fetchPage(this@NetworkHomeActivity, target, url)
                        }
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        result.onSuccess { loaded ->
                            if (loaded.videos.isNotEmpty()) {
                                browseCache.put(requestKey, loaded)
                                videos = loaded.videos
                                hasNextSearchPage = loaded.hasNext
                                nextSearchPageUrl = loaded.nextPageUrl
                            } else {
                                error = "网站暂未提供可用的搜索结果，请检查网络或稍后重试。"
                            }
                        }.onFailure {
                            if (it is CancellationException) throw it
                            error = "加载失败，请检查网络连接或稍后重试。"
                        }
                        loading = false
                    }
                }

                LaunchedEffect(Unit) {
                    withContext(Dispatchers.IO) { NetworkDownloads.resumePending(this@NetworkHomeActivity, category = "") }
                }

                LaunchedEffect(tab, listRefresh) {
                    val activeTab = tab
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        when (activeTab) {
                            NetworkTab.Tasks -> while (true) {
                                val (downloads, trash) = withContext(Dispatchers.IO) {
                                    NetworkDownloads.list(this@NetworkHomeActivity).filter { it.category.isEmpty() } to
                                        NetworkDownloads.trash(this@NetworkHomeActivity).filter { it.category.isEmpty() }
                                }
                                tasks = downloads
                                trashTasks = trash
                                delay(1_000L)
                            }
                            NetworkTab.Playlist, NetworkTab.Favorites, NetworkTab.History ->
                                managementRows = withContext(Dispatchers.IO) {
                                    when (activeTab) {
                                        NetworkTab.Playlist -> NetworkLibrary.playlist(this@NetworkHomeActivity)
                                        NetworkTab.Favorites -> NetworkLibrary.favorites(this@NetworkHomeActivity)
                                        else -> NetworkLibrary.history(this@NetworkHomeActivity)
                                    }
                                }
                            NetworkTab.Browse -> Unit
                        }
                    }
                }

                // 切换视频源时，搜索栏有内容就直接搜索；没有内容才加载新站点首页。
                LaunchedEffect(site.id, query.isBlank()) {
                    if (query.isBlank()) loadPage(site.homepage)
                }
                BackHandler(enabled = showHistoryPicker || tab != NetworkTab.Browse) {
                    if (showHistoryPicker) showHistoryPicker = false else tab = NetworkTab.Browse
                }

                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
                    Row(Modifier.fillMaxWidth().height(56.dp).background(MaterialTheme.colorScheme.background).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "\u8fd4\u56de", tint = MaterialTheme.colorScheme.onSurface) }
                        Text("\u7f51\u7edc\u64ad\u653e", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), maxLines = 1)
                        IconButton(
                            onClick = { startActivity(Intent(this@NetworkHomeActivity, NetworkSettingsActivity::class.java)) },
                            modifier = Modifier.semantics { contentDescription = "\u7f51\u64ad\u8bbe\u7f6e" }
                        ) { Icon(Icons.Default.Settings, "\u7f51\u64ad\u8bbe\u7f6e", tint = MaterialTheme.colorScheme.onSurface) }
                    }
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = query, onValueChange = { query = it }, modifier = Modifier.weight(1f).heightIn(min = 58.dp), singleLine = true,
                            placeholder = { Text("\u641c\u7d22${site.name}\u89c6\u9891") },
                            shape = RoundedCornerShape(18.dp),
                            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = MaterialTheme.colorScheme.surface, focusedContainerColor = MaterialTheme.colorScheme.surface),
                            keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { search(site, query) { value -> NetworkSites.addHistory(this@NetworkHomeActivity, value); loadPage(site.searchUrl(value), site, 1) } })
                        )
                        IconButton(onClick = { search(site, query) { value -> NetworkSites.addHistory(this@NetworkHomeActivity, value); loadPage(site.searchUrl(value), site, 1) } }) {
                            Icon(Icons.Default.Search, "\u641c\u7d22", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { showHistoryPicker = true }) { Icon(Icons.Default.History, "\u641c\u7d22\u5386\u53f2", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Box {
                            IconButton(onClick = { showSearchActions = true }, modifier = Modifier.size(48.dp).semantics { contentDescription = "\u9009\u62e9\u641c\u7d22\u7f51\u7ad9" }) {
                                Icon(Icons.Default.MoreVert, "\u9009\u62e9\u641c\u7d22\u7f51\u7ad9", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(30.dp))
                            }
                            DropdownMenu(expanded = showSearchActions, onDismissRequest = { showSearchActions = false }) {
                                sites.forEach { item ->
                                    DropdownMenuItem(text = { Text(if (selectedId == item.id) "\u2713 ${item.name}" else item.name) }, onClick = {
                                        val keyword = query.trim()
                                        selectedId = item.id
                                        NetworkSites.select(this@NetworkHomeActivity, item.id)
                                        showSearchActions = false
                                        if (keyword.isNotEmpty()) {
                                            NetworkSites.addHistory(this@NetworkHomeActivity, keyword)
                                            loadPage(item.searchUrl(keyword), item, 1)
                                        }
                                    })
                                }
                            }
                        }
                    }
                    if (tab == NetworkTab.Browse) {
                        if (loading && videos.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (error.isNotBlank() && videos.isNotEmpty()) {
                            Text(error, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        when {
                            loading && videos.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            error.isNotBlank() && videos.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            query.isBlank() -> LazyVerticalGrid(
                                columns = GridCells.Fixed(recommendationColumns),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                gridItems(videos, key = { "${it.siteId}|${it.id}|${it.url}" }) { video ->
                                    RecommendationCard(
                                        video = video,
                                        isFavorite = video.url in favorites,
                                        onOpen = { openDetail(video, site, false) },
                                        onFavorite = {
                                            val saved = NetworkRecord(video.id, video.title, video.url, site.name, video.poster)
                                            if (video.url in favorites) NetworkLibrary.remove(this@NetworkHomeActivity, NetworkLibrary.FAVORITES_KEY, saved.id)
                                            else NetworkLibrary.addFavorite(this@NetworkHomeActivity, saved)
                                            favorites = NetworkLibrary.favorites(this@NetworkHomeActivity).map { it.url }.toSet()
                                            listRefresh++
                                        }
                                    )
                                }
                            }
                            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                item(key = "search-result-sort") {
                                    Row(
                                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("\u6392\u5e8f\uff1a", style = MaterialTheme.typography.labelLarge, color = Color(0xFF455A64))
                                        TextButton(onClick = { showResultSortMenu = true }) {
                                            Text(effectiveResultSort.label)
                                        }
                                        DropdownMenu(expanded = showResultSortMenu, onDismissRequest = { showResultSortMenu = false }) {
                                            NetworkResultSort.values().forEach { option ->
                                                val enabled = when (option) {
                                                    NetworkResultSort.Relevance, NetworkResultSort.Name -> true
                                                    NetworkResultSort.Newest -> NetworkSearchResultPolicy.hasPublishedAt(videos)
                                                    NetworkResultSort.Size -> NetworkSearchResultPolicy.hasSize(videos)
                                                }
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(option.label + if (enabled) "" else "（\u7ad9\u70b9\u672a\u63d0\u4f9b\u6b64\u5b57\u6bb5）")
                                                    },
                                                    enabled = enabled,
                                                    onClick = { resultSort = option; showResultSortMenu = false }
                                                )
                                            }
                                        }
                                    }
                                }
                                items(orderedVideos, key = { "${it.siteId}|${it.id}|${it.url}" }) { video ->
                                    val resultSite = NetworkSites.defaults.firstOrNull { it.id == video.siteId } ?: site
                                    VideoCard(
                                        video,
                                        landscape,
                                        video.url in favorites,
                                        sourceName = resultSite.name.takeIf { !video.siteId.equals(site.id, ignoreCase = true) }.orEmpty(),
                                        onPlay = { openDetail(video, resultSite, false) },
                                        onDownload = { openDetail(video, resultSite, true) },
                                        onFavorite = {
                                            val saved = NetworkRecord(video.id, video.title, video.url, resultSite.name, video.poster)
                                            if (video.url in favorites) NetworkLibrary.remove(this@NetworkHomeActivity, NetworkLibrary.FAVORITES_KEY, saved.id)
                                            else NetworkLibrary.addFavorite(this@NetworkHomeActivity, saved)
                                            favorites = NetworkLibrary.favorites(this@NetworkHomeActivity).map { it.url }.toSet()
                                            listRefresh++
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        NetworkManagementTab(
                            modifier = Modifier.weight(1f),
                            tab = tab,
                            rows = managementRows,
                            tasks = tasks,
                            trashTasks = trashTasks,
                            onRestoreTask = { id -> NetworkDownloads.restore(this@NetworkHomeActivity, id); listRefresh++ },
                            onEmptyTrash = {
                                NetworkDownloads.trash(this@NetworkHomeActivity).filter { it.category == "" }
                                    .forEach { NetworkDownloads.purgeTrash(this@NetworkHomeActivity, it.id) }
                                listRefresh++
                            },
                            onOpenRecord = { record -> openRecord(record) },
                            onDeleteRecord = { list, id -> NetworkLibrary.remove(this@NetworkHomeActivity, list, id); listRefresh++ },
                            onClearHistory = { NetworkLibrary.clear(this@NetworkHomeActivity, NetworkLibrary.HISTORY_KEY); listRefresh++ },
                            onClearRecords = { key -> NetworkLibrary.clear(this@NetworkHomeActivity, key); listRefresh++ },
                            onClearTasks = {
                                NetworkDownloads.list(this@NetworkHomeActivity).filter { it.category == "" }
                                    .forEach { NetworkDownloads.delete(this@NetworkHomeActivity, it.id, removeFile = false) }
                                listRefresh++
                            },
                            onPauseTask = { id -> NetworkDownloads.pause(this@NetworkHomeActivity, id); listRefresh++ },
                            onResumeTask = { id -> NetworkDownloads.resume(this@NetworkHomeActivity, id); listRefresh++ },
                            onDeleteTask = { id, removeFile -> NetworkDownloads.delete(this@NetworkHomeActivity, id, removeFile); listRefresh++ },
                            onPurgeTask = { id -> NetworkDownloads.purgeTrash(this@NetworkHomeActivity, id); listRefresh++ },
                            onOpenTask = { task -> openNetworkTask(task) }
                        )
                    }
                    if (tab == NetworkTab.Browse && query.isNotBlank() && !loading &&
                        (error.isBlank() || currentSearchPage > 1)) {
                        Row(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                enabled = currentSearchPage > 1,
                                onClick = { loadPage(site.searchUrl(query, currentSearchPage - 1), site, currentSearchPage - 1) }
                            ) { Text("上一页") }
                            Text("第 $currentSearchPage 页", color = Color(0xFF455A64), modifier = Modifier.padding(horizontal = 12.dp))
                            TextButton(
                                enabled = hasNextSearchPage && error.isBlank(),
                                onClick = {
                                    loadPage(
                                        nextSearchPageUrl.ifBlank { site.searchUrl(query, currentSearchPage + 1) },
                                        site,
                                        currentSearchPage + 1
                                    )
                                }
                            ) { Text("下一页") }
                        }
                    }
                    OmniBottomNavigation(listOf(
                        OmniNavigationItem("\u64ad\u653e", OmniNavigationIcons.Play, tab == NetworkTab.Browse || tab == NetworkTab.Playlist) { tab = NetworkTab.Playlist; listRefresh++ },
                        OmniNavigationItem("\u4efb\u52a1", OmniNavigationIcons.Tasks, tab == NetworkTab.Tasks) { tab = NetworkTab.Tasks; listRefresh++ },
                        OmniNavigationItem("\u6536\u85cf", OmniNavigationIcons.Favorites, tab == NetworkTab.Favorites) { tab = NetworkTab.Favorites; listRefresh++ },
                        OmniNavigationItem("\u5386\u53f2", OmniNavigationIcons.History, tab == NetworkTab.History) { tab = NetworkTab.History; listRefresh++ }
                    ))
                }
                if (showHistoryPicker) AlertDialog(
                    onDismissRequest = { showHistoryPicker = false }, title = { Text("搜索历史") },
                    text = { LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(NetworkSites.history(this@NetworkHomeActivity), key = { it }) { term ->
                            TextButton(onClick = { query = term; showHistoryPicker = false; loadPage(site.searchUrl(term), site, 1) }, modifier = Modifier.fillMaxWidth()) { Text(term, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth()) }
                        }
                    } },
                    confirmButton = { TextButton(onClick = { NetworkSites.clearHistory(this@NetworkHomeActivity); showHistoryPicker = false }) { Text("清空") } },
                    dismissButton = { TextButton(onClick = { showHistoryPicker = false }) { Text("关闭") } }
                )
            }
        }
    }

    private fun search(site: NetworkSite, raw: String, submit: (String) -> Unit) {
        val value = raw.trim()
        if (value.isNotEmpty()) submit(value)
    }

    private fun openNetworkTask(task: NetworkDownloadTask) {
        val headers = task.headers
        fun header(name: String): String = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()
        val intent = Intent(this, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, task.title)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, task.siteName)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, task.refreshContext?.siteId.orEmpty())
            .putExtra(NetworkPlayerActivity.EXTRA_PROGRESS_URL, task.url)
            .putExtra(NetworkPlayerActivity.EXTRA_USER_AGENT, header("User-Agent"))
            .putExtra(NetworkPlayerActivity.EXTRA_REFERER, header("Referer"))
            .putExtra(NetworkPlayerActivity.EXTRA_ORIGIN, header("Origin"))
            .putExtra(NetworkPlayerActivity.EXTRA_COOKIE, header("Cookie"))
        if (task.status == "completed" && (task.path.startsWith("network-cache://") || task.path.startsWith("media-cache://"))) {
            intent.putExtra(NetworkPlayerActivity.EXTRA_URL, task.url)
                .putExtra(NetworkPlayerActivity.EXTRA_OFFLINE_CACHE_TASK_ID, task.id)
                .putExtra(NetworkPlayerActivity.EXTRA_OFFLINE_CACHE_ROOT, task.rootPath)
        } else if (task.status == "completed") {
            intent.putExtra(NetworkPlayerActivity.EXTRA_URL, task.path)
                .putExtra(NetworkPlayerActivity.EXTRA_LOCAL, true)
        } else {
            // Network downloads write to a temporary file until validation completes.
            // Preview the same media URL with its saved request headers instead of opening that partial file.
            intent.putExtra(NetworkPlayerActivity.EXTRA_URL, task.url)
        }
        startActivity(intent)
    }

    private fun openDetail(video: NetworkVideo, site: NetworkSite, autoDownload: Boolean) {
        startActivity(Intent(this, NetworkDetailActivity::class.java)
            .putExtra(NetworkDetailActivity.EXTRA_VIDEO_ID, video.id)
            .putExtra(NetworkDetailActivity.EXTRA_TITLE, video.title)
            .putExtra(NetworkDetailActivity.EXTRA_PAGE_URL, video.url)
            .putExtra(NetworkDetailActivity.EXTRA_DESCRIPTION, video.description)
            .putExtra(NetworkDetailActivity.EXTRA_POSTER, video.poster)
            .putExtra(NetworkDetailActivity.EXTRA_VIP_REQUIRED, video.vipRequired)
            .putExtra(NetworkDetailActivity.EXTRA_EPISODE_COUNT, video.episodeCount)
            .putExtra(NetworkDetailActivity.EXTRA_EPISODES, NetworkEpisodeJson.encode(video.episodes))
            .putExtra(NetworkDetailActivity.EXTRA_EPISODE_COLLECTION_ID, video.episodeCollectionId)
            .putExtra(NetworkDetailActivity.EXTRA_IS_SUPPLEMENTARY, video.isSupplementary)
            .putExtra(NetworkDetailActivity.EXTRA_SITE_ID, detailProviderSiteId(site, video))
            .putExtra(NetworkDetailActivity.EXTRA_SEARCH_SITE_ID, video.searchSiteId.ifBlank { site.id })
            .putExtra(NetworkDetailActivity.EXTRA_AUTO_DOWNLOAD, autoDownload))
    }

    private fun openRecord(record: NetworkRecord) {
        val extension = record.url.substringBefore('?').substringAfterLast('.', "").lowercase()
        val direct = record.url.startsWith("content://") || extension in setOf("mp4", "m4v", "m3u8", "webm", "mkv", "mov", "avi", "mpg", "mpeg", "3gp", "ogv", "ts", "mpd")
        if (!direct) {
            val site = NetworkSites.load(this).firstOrNull { it.name == record.siteName || it.id == record.siteName }
                ?: NetworkSites.defaults.firstOrNull { record.url.contains(it.homepage.substringAfter("https://").substringBefore('/')) }
                ?: NetworkSites.defaults.first()
            openDetail(NetworkVideo(record.id, record.title, record.url, record.poster), site, false)
            return
        }
        openResolvedRecord(record)
    }
    private fun openResolvedRecord(record: NetworkRecord) {
        NetworkLibrary.recordHistory(this, record)
        startActivity(Intent(this, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, record.url)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, record.title)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, record.siteName)
            .putExtra(NetworkPlayerActivity.EXTRA_POSTER, record.poster)
            .putExtra(NetworkPlayerActivity.EXTRA_POSITION, record.positionMs))
    }
}

@Composable
private fun VideoCard(video: NetworkVideo, landscape: Boolean, isFavorite: Boolean, sourceName: String = "", onPlay: () -> Unit, onDownload: () -> Unit, onFavorite: () -> Unit) {
    com.omniplayer.core.ui.OmniCard(Modifier.fillMaxWidth().clickable(onClick = onPlay)) {
        Row(Modifier.fillMaxWidth().padding(9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(if (landscape) 126.dp else 92.dp).height(if (landscape) 76.dp else 62.dp)) {
                NetworkPoster(video.poster, Modifier.fillMaxSize())
                IconButton(onClick = onFavorite, modifier = Modifier.align(Alignment.TopEnd).size(36.dp).background(Color.White.copy(alpha = .88f), CircleShape)) {
                    Icon(if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "${if (isFavorite) "取消收藏" else "收藏"}${video.title}", tint = if (isFavorite) Color(0xFFE53935) else Color(0xFF455A64))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (sourceName.isNotBlank()) {
                    Text("\u6765\u6e90\uff1a$sourceName", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary, maxLines = 1)
                }
                Text(video.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (video.isSupplementary) {
                    Text("\u82b1\u7d6e / \u9884\u544a\u7b49\uff08\u72ec\u7acb\u5185\u5bb9\uff09", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                }
                if (video.episodeCount > 0) Text("${video.episodeCount} 集", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                if (video.description.isNotBlank()) Text(video.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onPlay) { Icon(Icons.Default.PlayArrow, "播放${video.title}") }
            IconButton(onClick = onDownload) { Icon(Icons.Default.Download, "下载${video.title}") }
        }
    }
}

@Composable
private fun RecommendationCard(
    video: NetworkVideo,
    isFavorite: Boolean,
    onOpen: () -> Unit,
    onFavorite: () -> Unit
) {
    com.omniplayer.core.ui.OmniCard(
        Modifier.fillMaxWidth().clickable(onClick = onOpen)
            .semantics { contentDescription = "打开推荐：${video.title}" },
    ) {
        Column(Modifier.fillMaxWidth().padding(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(0.68f)) {
                NetworkPoster(video.poster, Modifier.fillMaxSize())
                IconButton(
                    onClick = onFavorite,
                    modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).size(30.dp)
                        .background(Color.White.copy(alpha = .9f), CircleShape)
                ) {
                    Icon(
                        if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        "${if (isFavorite) "取消收藏" else "收藏"}${video.title}",
                        modifier = Modifier.size(18.dp),
                        tint = if (isFavorite) Color(0xFFE53935) else Color(0xFF455A64)
                    )
                }
            }
            Text(
                video.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp)
            )
        }
    }
}

@Composable
private fun NetworkPoster(url: String, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFFE3E9EC)), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Home, null, tint = Color(0xFF9AA8AE))
        CachedRemoteImage(url, null, Modifier.fillMaxSize(), ContentScale.Crop, feature = "network")
    }
}
@Composable
private fun NetworkManagementTab(
    modifier: Modifier = Modifier,
    tab: NetworkTab,
    rows: List<NetworkRecord>,
    tasks: List<NetworkDownloadTask>,
    trashTasks: List<NetworkDownloadTask>,
    onRestoreTask: (String) -> Unit,
    onEmptyTrash: () -> Unit,
    onOpenRecord: (NetworkRecord) -> Unit,
    onDeleteRecord: (String, String) -> Unit,
    onClearHistory: () -> Unit,
    onClearRecords: (String) -> Unit,
    onClearTasks: () -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onDeleteTask: (String, Boolean) -> Unit,
    onPurgeTask: (String) -> Unit,
    onOpenTask: (NetworkDownloadTask) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var selected by remember(tab) { mutableStateOf(emptySet<String>()) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteData by remember { mutableStateOf(false) }
    var taskSort by remember(tab) { mutableStateOf("下载时间") }
    var taskDescending by remember(tab) { mutableStateOf(true) }
    var showRecycleBin by remember(tab) { mutableStateOf(false) }
    val displayedTasks = if (showRecycleBin && tab == NetworkTab.Tasks) trashTasks else tasks
    val sortedTasks = remember(displayedTasks, taskSort, taskDescending) {
        val comparator = when (taskSort) {
            "文件名称" -> compareBy<NetworkDownloadTask> { it.title.lowercase() }
            "文件大小" -> compareBy { it.total }
            "下载速度" -> compareBy { it.speed }
            else -> compareBy { it.createdAt }
        }.thenBy { it.id }
        if (taskDescending) displayedTasks.sortedWith(comparator.reversed()) else displayedTasks.sortedWith(comparator)
    }
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(when (tab) { NetworkTab.Playlist -> "\u64ad\u653e\u5217\u8868"; NetworkTab.Tasks -> if (showRecycleBin) "\u4e0b\u8f7d\u56de\u6536\u7ad9" else "\u4e0b\u8f7d\u4efb\u52a1"; NetworkTab.Favorites -> "\u6211\u7684\u6536\u85cf"; NetworkTab.History -> "\u64ad\u653e\u5386\u53f2"; else -> "\u7f51\u64ad" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }
        if (tab == NetworkTab.Tasks) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                com.omniplayer.core.ui.ManagementSelectionActions(
                    modifier = Modifier.weight(1f),
                    selectedCount = selected.size,
                    onSelectAll = { selected = displayedTasks.map { it.id }.toSet() },
                    onClearSelection = { selected = emptySet() },
                    onDeleteSelected = { if (selected.isNotEmpty()) { deleteData = false; confirmDelete = true } },
                    onClearAll = { confirmClear = true }
                )
                if (showRecycleBin && trashTasks.isNotEmpty()) IconButton(onClick = { confirmClear = true }) { Icon(Icons.Default.DeleteForever, "清空回收站") }
                TextButton(onClick = { showRecycleBin = !showRecycleBin; selected = emptySet() }) { Text(if (showRecycleBin) "任务" else "回收站 (${trashTasks.size})") }
                com.omniplayer.core.ui.SharedSortMenu(
                    options = listOf("文件名称", "文件大小", "下载时间", "下载速度"),
                    selected = taskSort,
                    descending = taskDescending,
                    descriptionPrefix = "任务排序：",
                    onSelect = { field, descending -> taskSort = field; taskDescending = descending }
                )
            }
        } else {
            com.omniplayer.core.ui.ManagementSelectionActions(
                selectedCount = selected.size,
                onSelectAll = { selected = rows.map { it.id }.toSet() },
                onClearSelection = { selected = emptySet() },
                onDeleteSelected = {
                    when (tab) {
                        NetworkTab.Playlist -> selected.forEach { onDeleteRecord(NetworkLibrary.PLAYLIST_KEY, it) }
                        NetworkTab.Favorites -> selected.forEach { onDeleteRecord(NetworkLibrary.FAVORITES_KEY, it) }
                        NetworkTab.History -> selected.forEach { onDeleteRecord(NetworkLibrary.HISTORY_KEY, it) }
                        else -> Unit
                    }
                    selected = emptySet()
                },
                onClearAll = { confirmClear = true }
            )
        }
        when (tab) {
            NetworkTab.Playlist, NetworkTab.Favorites, NetworkTab.History -> if (rows.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text("暂无记录") } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(rows, key = { "${it.id}|${it.url}" }) { row ->
                    ListItem(
                        headlineContent = { Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("${row.siteName} · ${formatDuration(row.positionMs)} / ${formatDuration(row.durationMs)}", maxLines = 1) },
                        leadingContent = { Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(row.id in selected, { checked -> selected = if (checked) selected + row.id else selected - row.id }); NetworkPoster(row.poster, Modifier.size(52.dp, 42.dp)) } },
                        trailingContent = { Row {
                            IconButton(onClick = { onOpenRecord(row) }) { Icon(Icons.Default.PlayArrow, "打开") }
                            IconButton(onClick = {
                                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("网络播放记录", row.url))
                                android.widget.Toast.makeText(context, "已复制", android.widget.Toast.LENGTH_SHORT).show()
                            }) { Icon(Icons.Default.ContentCopy, "复制") }
                            IconButton(onClick = { onDeleteRecord(when (tab) { NetworkTab.Playlist -> NetworkLibrary.PLAYLIST_KEY; NetworkTab.Favorites -> NetworkLibrary.FAVORITES_KEY; else -> NetworkLibrary.HISTORY_KEY }, row.id) }) { Icon(Icons.Default.Delete, "删除") }
                        } },
                        modifier = Modifier.clickable { onOpenRecord(row) }
                    )
                }
            }
            NetworkTab.Tasks -> if (sortedTasks.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text(if (showRecycleBin) "回收站为空" else "暂无下载任务") } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sortedTasks, key = { it.id }) { task ->
                    val mediaTask = com.omniplayer.core.media.MediaDownloadTask(
                        task.id, task.title, task.url, task.bytes, task.total, task.speed, task.status, task.progress, task.createdAt,
                        task.speedSampleAtElapsedMs
                    )
                    com.omniplayer.core.ui.DownloadTaskCard(
                        task = mediaTask,
                        selected = task.id in selected,
                        inTrash = showRecycleBin,
                        onSelected = { checked -> selected = if (checked) selected + task.id else selected - task.id },
                        onPauseResume = { if (task.status in setOf("downloading", "queued")) onPauseTask(task.id) else onResumeTask(task.id) },
                        onOpen = { onOpenTask(task) },
                        onDelete = { selected = setOf(task.id); deleteData = false; confirmDelete = true },
                        onRestore = { onRestoreTask(task.id) },
                        onPurge = { selected = setOf(task.id); confirmDelete = true },
                        onClick = { if (!showRecycleBin && task.status != "deleting") onOpenTask(task) }
                    )
                }
            }
            else -> Unit
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(if (showRecycleBin) "永久删除所选 ${selected.size} 项？" else "删除所选 ${selected.size} 项？") },
        text = {
            if (showRecycleBin) Text("将永久删除回收站中的下载文件。")
            else Column {
                Text("勾选后永久删除下载文件及任务专属文件夹；不勾选时，任务移入回收站并保留已有文件。")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(deleteData, { deleteData = it })
                    Text("同时删除本机下载文件")
                }
            }
        },
        confirmButton = { TextButton(onClick = {
            if (showRecycleBin) selected.forEach(onPurgeTask)
            else selected.forEach { onDeleteTask(it, deleteData) }
            selected = emptySet(); confirmDelete = false
        }) { Text("确认删除") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
    )
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("清空当前列表？") },
        text = { Text(if (tab == NetworkTab.Tasks) if (showRecycleBin) "将永久删除回收站内文件。" else "将任务移入回收站并保留已有文件。" else "只清除当前列表记录。") },
        confirmButton = { TextButton(onClick = {
            when (tab) {
                NetworkTab.Playlist -> onClearRecords(NetworkLibrary.PLAYLIST_KEY)
                NetworkTab.Favorites -> onClearRecords(NetworkLibrary.FAVORITES_KEY)
                NetworkTab.Tasks -> if (showRecycleBin) onEmptyTrash() else onClearTasks()
                NetworkTab.History -> onClearHistory()
                else -> Unit
            }
            selected = emptySet(); confirmClear = false
        }) { Text("确认清空") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } }
    )
}

private fun taskStatusLabel(status: String): String = when {
    status == "converting" -> "正在整理视频文件"
    status == "downloading" -> "下载中"
    status == "queued" -> "排队中"
    status == "paused" -> "已暂停"
    status == "completed" -> "已完成"
    status == "deleting" -> "正在删除文件"
    status.startsWith("delete-failed:") -> "删除失败：${status.removePrefix("delete-failed:").trim()}"
    status.startsWith("failed:") -> "下载失败：${status.removePrefix("failed:").trim()}"
    else -> status
}

private fun formatDuration(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 -> "%.1fMB".format(bytes / 1024.0 / 1024)
    bytes >= 1024 -> "%.1fKB".format(bytes / 1024.0)
    else -> "${bytes}B"
}
