package com.omniplayer
import com.omniplayer.core.*
import com.omniplayer.core.ui.OmniBottomNavigation
import com.omniplayer.core.ui.OmniNavigationItem
import com.omniplayer.core.ui.OmniNavigationIcons
import com.omniplayer.live.*
import com.omniplayer.magnet.*
import com.omniplayer.network.NetworkHomeActivity
import com.omniplayer.movie.MovieHomeActivity
import com.omniplayer.settings.*

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

internal val ink = Color(0xFF14202B)
internal val teal = Color(0xFF087F79)
private const val PREFS_NAME = "player-settings"

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {
    private var magnetWebView: WebView? = null
    private var activeQuery = ""
    private var activeProvider = ""
    private var searchPageUrl = ""
    private var firstPageLoad = true
    private var searchBridge: MagnetSearchBridge? = null
    private var searchNeedsFormSubmit = false
    private var navigateHome: (() -> Unit)? = null
    private var torrentTasksReady = false
    private var hadAllFilesAccess = false
    internal var startupInitializedForTest = false
        private set

    // 搜索页内部的防重试计数与状态，跨页面切换时显式重置。
    private var dobtFrameNavigated = false
    private var dobtPageRetries = 0
    private var hdzuHttpRetries = 0
    private var hdzuRetryUrl = ""
    private var clgChallengeAttemptedUrl = ""

    // 扫描脚本缓存与节流，避免加载过程中反复读磁盘、重复注入脚本卡住 WebView。
    private var magnetScanScript: String? = null
    private var lastScanUrl = ""
    private var lastScanAt = 0L
    // 复用 WebView 导航期间丢弃上一页残留的扫描回调，避免翻页/换源时混入旧结果。
    private var searchNavigationPending = false
    private var pendingSearchUrl = ""

    private fun isCiliduoHost(host: String): Boolean =
        host.lowercase().removePrefix("www.") in setOf("ciliduo.org", "ciliduo.cyou", "ciliduo.de")

    private fun isCiliduoAddressPage(providerHost: String, pageUrl: String): Boolean =
        providerHost.equals("ciliduo.org", true) &&
            Uri.parse(pageUrl).host.orEmpty().lowercase().removePrefix("www.") in setOf("ciliduo.org", "ciliduo.cyou")

    private fun isSiteNativePager(homepage: String): Boolean {
        val host = Uri.parse(homepage).host.orEmpty()
        return host.equals("clg.im", true) || isCiliduoHost(host)
    }

    private fun matchesExpectedSearchNavigation(rawUrl: String?): Boolean {
        val expected = pendingSearchUrl
        val actual = rawUrl.orEmpty()
        if (expected.isBlank() || actual.isBlank()) return false
        if (actual == expected) return true
        val expectedHost = Uri.parse(expected).host.orEmpty().removePrefix("www.")
        val actualHost = Uri.parse(actual).host.orEmpty().removePrefix("www.")
        val mirrorLabel = actualHost.removePrefix("clg").removeSuffix(".top")
        val isClgMirror = actualHost.startsWith("clg", true) && actualHost.endsWith(".top", true) &&
            mirrorLabel.isNotEmpty() && mirrorLabel.all(Char::isDigit)
        if (expectedHost.equals("clg.im", true) && isClgMirror) return true
        if (expectedHost.equals("ciliduo.org", true) && isCiliduoHost(actualHost)) return true
        return expectedHost.isNotBlank() && expectedHost.equals(actualHost, true)
    }

    private suspend fun initializeTorrentTasks() = withContext(Dispatchers.IO) {
        if (!torrentTasksReady) {
            // 恢复任务会解析任务 JSON、校正目录并做文件系统检查，
            // 第二次启动时数据较多，必须离开主线程否则首帧空白。
            TorrentTasks.initialize(this@MainActivity)
            torrentTasksReady = true
        }
        TorrentTasks.migrateStorageRoots(this@MainActivity)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        navigateHome?.invoke()
    }

    override fun onResume() {
        super.onResume()
        PendingUpdateInstaller.resume(this)
        val hasAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        if (hasAccess && !hadAllFilesAccess) {
            lifecycleScope.launch {
                (application as OmniPlayerApplication).awaitStorageBootstrap()
                SettingsStore.resetFailedRootMoves()
                withContext(Dispatchers.IO) {
                    UserDataBackup.restoreIfNeeded(this@MainActivity)
                    SettingsStore.root(this@MainActivity, download = true)
                    SettingsStore.root(this@MainActivity, download = false)
                }
                initializeTorrentTasks()
            }
        }
        hadAllFilesAccess = hasAccess
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UpdateInstallNotice.clear(this)
        if (savedInstanceState == null) PendingUpdateInstaller.resetForAppLaunch()
        val updateState = SettingsStore.prefs(this).getString("update-state", "")
        if (updateState == "queued" || updateState == "downloading") AppUpdater.resume(this)
        hadAllFilesAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        val inbound = intent?.data?.takeIf { it.scheme.equals("magnet", true) }?.toString()?.let(::normalizeMagnetUri)
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val debug = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        val requestedEngine = if (debug) intent.getStringExtra("test-engine") else null
        val requestedQuery = if (debug) intent.getStringExtra("test-query") ?: intent.getStringExtra("test-query-base64")?.let { encoded -> runCatching { String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT), Charsets.UTF_8) }.getOrNull() } else null
        setContent {
            val initialCanvas = DisplaySettings.background(this@MainActivity)
            AppTheme(colorScheme = lightColorScheme(
                primary = teal,
                secondary = Color(0xFF00A89B),
                background = initialCanvas,
                surface = Color.White,
                onBackground = ink,
                onSurface = ink
            )) {
                val canvas = DisplaySettings.background(this@MainActivity)
                var availableUpdate by remember { mutableStateOf<AppUpdater.Release?>(null) }
                var startupReady by remember { mutableStateOf(false) }
                val updateScope = rememberCoroutineScope()
                LaunchedEffect(Unit) {
                    val updatePrefs = SettingsStore.prefs(this@MainActivity)
                    while (true) {
                        if (updatePrefs.getBoolean("auto-update-check", true)) {
                            if (!UpdatePromptGate.promptedThisProcess) {
                                runCatching { AppUpdater.latest(this@MainActivity) }
                                    .onSuccess { release ->
                                        if (release != null) {
                                            UpdatePromptGate.promptedThisProcess = true
                                            availableUpdate = release
                                        }
                                    }
                                }
                        }
                        val now = System.currentTimeMillis()
                        val retryAt = maxOf(
                            updatePrefs.getLong("update-release-api-rate-limit-until", 0L),
                            updatePrefs.getLong("update-check-retry-until", 0L)
                        )
                        val waitMillis = if (retryAt > now) retryAt - now + 1_000L else 12L * 60 * 60 * 1_000
                        delay(waitMillis.coerceAtLeast(1_000L))
                    }
                }
                var keyword by remember { mutableStateOf(requestedQuery.orEmpty()) }
                var magnet by remember { mutableStateOf("") }
                var searchProviders by remember { mutableStateOf(SearchEngineStore.load(this@MainActivity)) }
                var selectedTab by rememberSaveable { mutableStateOf(intent.getStringExtra("open-tab") ?: if (inbound != null || !requestedQuery.isNullOrBlank()) "搜索" else "门户") }
                SideEffect { navigateHome = { selectedTab = "门户" } }
                var showEngineMenu by remember { mutableStateOf(false) }
                var showCustomDialog by remember { mutableStateOf(false) }
                var customName by remember { mutableStateOf(prefs.getString("custom-name", "自定义搜索") ?: "自定义搜索") }
                var customUrl by remember { mutableStateOf(prefs.getString("custom-url", "") ?: "") }
                val storedSearchName = requestedEngine ?: prefs.getString("search-name", null)
                val storedProvider = searchProviders.firstOrNull { it.name == storedSearchName || (requestedEngine != null && runCatching { Uri.parse(it.homepage).host.equals(requestedEngine, ignoreCase = true) }.getOrDefault(false)) }
                val storedCustomIsValid = storedSearchName == customName && customUrl.startsWith("https://") ||
                    storedSearchName == customName && customUrl.startsWith("http://")
                var selectedName by remember { mutableStateOf(storedProvider?.name ?: if (storedCustomIsValid) customName else SearchEngineStore.defaultName()) }
                var selectedUrl by remember { mutableStateOf(storedProvider?.homepage ?: if (storedCustomIsValid) customUrl else searchProviders.firstOrNull { it.name == SearchEngineStore.defaultName() }?.homepage.orEmpty()) }
                var error by remember { mutableStateOf("") }
                var searchState by remember { mutableStateOf("idle") }
                var searchMessage by remember { mutableStateOf("") }
                var searchTrigger by remember { mutableIntStateOf(0) }
                var showSearchBrowser by remember { mutableStateOf(false) }
                var currentSearchUrl by remember { mutableStateOf("") }
                val results = remember { mutableStateListOf<MagnetResult>() }
                var pageNumber by remember { mutableIntStateOf(1) }
                var sourcePages by remember { mutableIntStateOf(0) }
                var searchComplete by remember { mutableStateOf(false) }
                var scannerReady by remember { mutableStateOf(false) }
                var completionTicket by remember { mutableIntStateOf(0) }
                var nextPage by remember { mutableStateOf("") }
                val pageUrls = remember { mutableStateMapOf<Int, String>() }
                val pageCache = remember { mutableStateMapOf<Int, List<MagnetResult>>() }
                val pageNext = remember { mutableStateMapOf<Int, String>() }
                val downloads = remember { mutableStateListOf<LibraryEntry>() }
                val favorites = remember { mutableStateListOf<LibraryEntry>() }
                val playbacks = remember { mutableStateListOf<LibraryEntry>() }
                val focus = LocalFocusManager.current
                val lifecycleOwner = LocalLifecycleOwner.current
                val magnetSection = selectedTab != "门户"

                BackHandler(enabled = selectedTab == "搜索结果") {
                    selectedTab = "搜索"
                }
                BackHandler(enabled = selectedTab == "门户") { finish() }
                BackHandler(enabled = selectedTab == "历史") { selectedTab = "播放" }
                BackHandler(enabled = selectedTab in setOf("搜索", "播放", "下载", "收藏", "任务")) { selectedTab = "门户" }

                val libraryScope = rememberCoroutineScope()
                val reloadingLibrary = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
                fun reloadLibrary() {
                    // 读取任务、迁移缓存、解析历史都会触碰磁盘和 SharedPreferences，
                    // 放到 IO 线程执行，避免启动或定时刷新时阻塞主线程造成白屏。
                    if (!reloadingLibrary.compareAndSet(false, true)) return
                    libraryScope.launch {
                        try {
                            val snapshot = withContext(Dispatchers.IO) {
                                TorrentTasks.tasks.values.forEach { StoredVideos.sync(this@MainActivity, it) }
                                LibraryStore.migrateCachesToDownloads(this@MainActivity)
                                Triple(
                                    LibraryStore.readDownloads(this@MainActivity),
                                    LibraryStore.readFavorites(this@MainActivity),
                                    LibraryStore.readPlaybacks(this@MainActivity)
                                )
                            }
                            downloads.clear()
                            downloads.addAll(snapshot.first)
                            favorites.clear()
                            favorites.addAll(snapshot.second)
                            playbacks.clear()
                            playbacks.addAll(snapshot.third)
                        } finally {
                            reloadingLibrary.set(false)
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    try {
                        (application as OmniPlayerApplication).awaitStorageBootstrap()
                        initializeTorrentTasks()
                        reloadLibrary()
                        startupReady = true
                        startupInitializedForTest = true
                    } catch (error: Exception) {
                        android.util.Log.e("OmniPlayer", "Background media restore failed", error)
                        // Keep the home screen available if an old or manually
                        // removed task file cannot be restored. A later launch
                        // can retry without trapping the user behind a dialog.
                        startupReady = true
                    }
                }

                fun syncSearchResultSizes() {
                    results.forEachIndexed { index, result ->
                        val hash = Regex("(?i)xt=urn:btih:([0-9a-f]{40})").find(result.magnet)?.groupValues?.get(1)?.lowercase() ?: return@forEachIndexed
                        val total = TorrentTasks.tasks[hash]?.files?.sumOf { it.size } ?: 0L
                        val files = TorrentTasks.tasks[hash]?.files.orEmpty()
                        val parsedFormat = torrentResourceFormat(files, result.magnet)
                        if (total > 0L || parsedFormat.isNotBlank()) results[index] = result.copy(
                            bytes = total.takeIf { it > 0L } ?: result.bytes,
                            sizeText = if (total > 0L) formatLibraryBytes(total) else result.sizeText,
                            format = parsedFormat.ifBlank { result.format }
                        )
                    }
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            if (startupReady) reloadLibrary()
                            if (requestedEngine == null) {
                            searchProviders = SearchEngineStore.load(this@MainActivity)
                            selectedName = prefs.getString("search-name", SearchEngineStore.defaultName()) ?: SearchEngineStore.defaultName()
                            selectedUrl = searchProviders.firstOrNull { it.name == selectedName }?.homepage ?: prefs.getString("search-url", "") ?: ""
                            }
                            customName = prefs.getString("custom-name", "自定义搜索") ?: "自定义搜索"
                            customUrl = prefs.getString("custom-url", "") ?: ""
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                LaunchedEffect(startupReady) {
                    if (!startupReady) return@LaunchedEffect
                    while (true) { reloadLibrary(); syncSearchResultSizes(); delay(1500) }
                }

                LaunchedEffect(searchTrigger) {
                    if (searchTrigger == 0) return@LaunchedEffect
                    var activeMillis = 0L
                    while (activeMillis < 40_000L) {
                        delay(250L)
                        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) activeMillis += 250L
                    }
                    // Keep the active search page intact while PlayerActivity is
                    // covering this Activity. Its scanner can be paused by Android;
                    // expiring it in the background produced a stale failure banner
                    // when the user returned to the results.
                    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        !searchComplete && searchState !in listOf("idle","empty","error")) {
                        searchComplete = true
                        magnetWebView?.evaluateJavascript("window.__fmpStopped=true",null)
                        searchState = if (results.isEmpty()) "timeout" else "results"
                        searchMessage = if (results.isEmpty()) "搜索未完成" else ""
                    }
                }

                fun beginSearch() {
                    val q = keyword.trim()
                    if (q.isEmpty()) {
                        error = "先输入要搜索的关键词"
                        return
                    }
                    HistoryStore.record(this@MainActivity,"搜索",HistoryEntry(q,q,System.currentTimeMillis()))
                    focus.clearFocus()
                    error = ""
                    sourcePages=0;searchComplete=false;scannerReady=false;pageNumber = 1; nextPage = ""; pageUrls.clear(); pageCache.clear(); pageNext.clear()
                    dobtFrameNavigated=false; dobtPageRetries=0; hdzuHttpRetries=0; hdzuRetryUrl=""
                    results.clear()
                    selectedTab = "搜索结果"
                    searchState = "loading"
                    searchMessage = "搜索中"
                    activeQuery = q
                    activeProvider = selectedName
                    val provider = searchProviders.firstOrNull { it.name == selectedName }
                    val template = provider?.queryUrl ?: selectedUrl.takeIf { it.contains("%s") }
                    currentSearchUrl = template?.replace("%s", URLEncoder.encode(q, "UTF-8")) ?: selectedUrl
                    searchNeedsFormSubmit = template == null
                    searchPageUrl = currentSearchUrl
                    pendingSearchUrl = searchPageUrl
                    searchNavigationPending = true
                    firstPageLoad = true
                    searchTrigger++
                }

                fun changePage(number: Int, url: String) {
                    if (url.isBlank() || number < 1) return
                    pageCache[pageNumber] = results.toList(); pageNext[pageNumber] = nextPage
                    pageNumber = number; nextPage = pageNext[number].orEmpty()
                    dobtFrameNavigated=false; dobtPageRetries=0; hdzuHttpRetries=0; hdzuRetryUrl=""
                    results.clear(); results.addAll(pageCache[number].orEmpty())
                    pageUrls[number] = url
                    firstPageLoad = false; searchNeedsFormSubmit = false
                    searchState = if (results.isEmpty()) "loading" else "results"
                    searchComplete = false; scannerReady = false; searchMessage = "搜索中"
                    val providerHomepage = searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty()
                    if (url.startsWith("javascript:", ignoreCase = true) || isSiteNativePager(providerHomepage)) {
                        searchNavigationPending = true
                        pendingSearchUrl = url.takeUnless { it.startsWith("javascript:", true) }.orEmpty()
                        // These sites require their own pagination handler; loading the
                        // advertised URL directly can return a challenge or shell page.
                        val ticket = ++completionTicket
                        magnetWebView?.evaluateJavascript("window.__fmpNavigateSourcePage($number)") { clicked ->
                            if (clicked != "true" && pageNumber == number && !searchComplete) {
                                searchNavigationPending = false
                                pendingSearchUrl = ""
                                searchComplete = true
                                searchState = if (results.isEmpty()) "timeout" else "results"
                                searchMessage = if (results.isEmpty()) "搜索未完成" else ""
                            }
                        }
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            if (ticket == completionTicket && pageNumber == number && !searchComplete &&
                                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                searchNavigationPending = false
                                pendingSearchUrl = ""
                                searchComplete = true
                                searchState = if (results.isEmpty()) "timeout" else "results"
                                searchMessage = if (results.isEmpty()) "搜索未完成" else ""
                            }
                        }, 40_000L)
                    } else {
                        currentSearchUrl = url; searchPageUrl = url
                        pendingSearchUrl = url
                        searchNavigationPending = true
                        searchTrigger++
                    }
                }

                LaunchedEffect(Unit) { if (!requestedQuery.isNullOrBlank()) beginSearch() }
                LaunchedEffect(searchState, results.toList(), pageNumber, nextPage, sourcePages, searchComplete) {
                    if (debug && searchTrigger > 0) {
                        val rows = JSONArray()
                        results.forEach { rows.put(JSONObject().put("title", it.title).put("magnet", it.magnet).put("bytes",it.bytes).put("sizeText",it.sizeText).put("type",it.type).put("heat",it.heat).put("publishedAt",it.publishedAt).put("format",it.format).put("fileCount",it.fileCount)) }
                        java.io.File(filesDir, "search-check.json").writeText(JSONObject().put("engine", activeProvider)
                            .put("page", pageNumber).put("totalPages",sourcePages).put("complete",searchComplete).put("next", nextPage).put("query", activeQuery).put("state", searchState).put("message", searchMessage).put("results", rows)
                            .put("webUrl", magnetWebView?.url.orEmpty()).put("webProgress", magnetWebView?.progress ?: 0)
                            .put("navigationPending", searchNavigationPending).put("pendingUrl", pendingSearchUrl).toString())
                    }
                }

                if (showCustomDialog) {
                    AlertDialog(
                        onDismissRequest = { showCustomDialog = false },
                        title = { Text("自定义搜索引擎") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(customName, { customName = it }, label = { Text("引擎名称") }, singleLine = true)
                                OutlinedTextField(customUrl, { customUrl = it }, label = { Text("搜索网站地址") }, singleLine = true)
                                Text("填写搜索地址；用 %s 代表关键词。没有 %s 时会尝试自动填写网页搜索框。", style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                val url = customUrl.trim()
                                if (url.startsWith("https://") || url.startsWith("http://")) {
                                    val name = customName.trim().ifBlank { "自定义搜索" }
                                    val existing = searchProviders.indexOfFirst { it.name == name }
                                    val endpoint = url.substringBefore("%s").trimEnd('?', '&', '=')
                                    val row = SearchProvider(name, endpoint.ifBlank { url }, url.takeIf { it.contains("%s") })
                                    val changed = searchProviders.toMutableList()
                                    if (existing >= 0) changed[existing] = row else if (changed.size < 10) changed.add(row) else error = "最多支持 10 个搜索引擎，请先编辑或删除一个"
                                    if (error.isBlank()) runCatching {
                                        SearchEngineStore.save(this@MainActivity, changed, name)
                                        searchProviders = changed
                                        selectedName = name
                                        selectedUrl = row.homepage
                                        showCustomDialog = false
                                        // 保存自定义引擎即切换搜索源，关键词存在时直接开始搜索。
                                        if (keyword.isNotBlank()) beginSearch()
                                    }.onFailure { error = "无法保存搜索引擎：${it.localizedMessage}" }
                                } else error = "地址需要以 http:// 或 https:// 开头"
                            }) { Text("保存并使用") }
                        },
                        dismissButton = { TextButton(onClick = { showCustomDialog = false }) { Text("取消") } }
                    )
                }

                Scaffold(
                    containerColor = canvas,
                    topBar = {
                        if (magnetSection) TopAppBar(
                            title = { Text(if (selectedTab == "搜索结果") "搜索结果" else "磁力播放", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
                            navigationIcon = { IconButton(onClick = { if (selectedTab == "搜索结果") selectedTab = "搜索" else selectedTab = "门户" }) { Icon(Icons.Default.ArrowBack, if (selectedTab == "搜索结果") "返回搜索" else "返回主页") } },
                            actions = { IconButton(
                                onClick = { startActivity(Intent(this@MainActivity, SettingsActivity::class.java).putExtra("section", "magnet")) },
                                modifier = Modifier.semantics { contentDescription = "磁播模块设置" }
                            ) { Icon(Icons.Default.Settings, contentDescription = "磁播设置") } }
                        )
                    },
                    bottomBar = {
                        if (magnetSection) OmniBottomNavigation(listOf(
                            OmniNavigationItem("\u64ad\u653e", OmniNavigationIcons.Play, selectedTab == "\u64ad\u653e") { selectedTab = "\u64ad\u653e"; reloadLibrary() },
                            OmniNavigationItem("\u4efb\u52a1", OmniNavigationIcons.Tasks, selectedTab in setOf("\u4efb\u52a1", "\u4e0b\u8f7d")) { selectedTab = "\u4efb\u52a1"; reloadLibrary() },
                            OmniNavigationItem("\u6536\u85cf", OmniNavigationIcons.Favorites, selectedTab == "\u6536\u85cf") { selectedTab = "\u6536\u85cf"; reloadLibrary() },
                            OmniNavigationItem("\u5386\u53f2", OmniNavigationIcons.History, selectedTab == "\u5386\u53f2") { selectedTab = "\u5386\u53f2" }
                        )) else OmniBottomNavigation(listOf(
                            OmniNavigationItem("\u9996\u9875", OmniNavigationIcons.Home, selectedTab == "\u95e8\u6237") { selectedTab = "\u95e8\u6237" },
                            OmniNavigationItem("\u8bbe\u7f6e", OmniNavigationIcons.Settings, false) { startActivity(Intent(this@MainActivity, SettingsActivity::class.java).putExtra("section", "menu")) }
                        ))
                    }
                ) { insets ->
                    Box(Modifier.fillMaxSize().background(canvas).padding(insets)) {
                        when (selectedTab) {
                            "门户" -> {
                                val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                                Column(Modifier.fillMaxSize().then(if (landscape) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(if (landscape) 12.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 8.dp)) {
                                Spacer(Modifier.height(if (landscape) 0.dp else 4.dp))
                                Text("OmniPlayer", style = if (landscape) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = teal)
                                Text("万能播放器", style = MaterialTheme.typography.bodyLarge, color = ink)
                                Spacer(Modifier.height(if (landscape) 0.dp else 12.dp))
                                val cardModifier = if (landscape) Modifier.weight(1f).fillMaxHeight() else Modifier.fillMaxWidth().height(148.dp)
                                if (landscape) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Card(cardModifier.clickable { startActivity(Intent(this@MainActivity, IptvActivity::class.java)) }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                        Row(Modifier.fillMaxSize().padding(22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                        Text("📺", fontSize = 38.sp)
                                        Column { Text("电视直播", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("频道直播 · 收藏常看频道", style = MaterialTheme.typography.bodyMedium) }
                                        }
                                    }
                                    Card(cardModifier.clickable { selectedTab = "搜索" }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                        Row(Modifier.fillMaxSize().padding(22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                        Text("🧲", fontSize = 38.sp)
                                        Column { Text("磁力播放", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("搜索 · 解析 · 下载 · 播放", style = MaterialTheme.typography.bodyMedium) }
                                        }
                                    }
                                    Card(cardModifier.clickable { startActivity(Intent(this@MainActivity, NetworkHomeActivity::class.java)) }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                        Row(Modifier.fillMaxSize().padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Text("🌐", fontSize = 34.sp)
                                            Column { Text("网络播放", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("浏览 · 搜索视频网站", style = MaterialTheme.typography.bodyMedium) }
                                        }
                                    }
                                    Card(cardModifier.clickable { startActivity(Intent(this@MainActivity, MovieHomeActivity::class.java)) }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                        Row(Modifier.fillMaxSize().padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Icon(Icons.Default.Movie, contentDescription = "影视播放", modifier = Modifier.size(38.dp), tint = Color(0xFF087F79))
                                            Column { Text("\u5f71\u89c6\u64ad\u653e", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("\u641c\u7d22 \u00b7 \u63a8\u8350 \u00b7 \u6536\u85cf \u00b7 \u5386\u53f2", style = MaterialTheme.typography.bodyMedium) }
                                        }
                                    }
                                }
                                else {
                                    Card(Modifier.fillMaxWidth().height(if (landscape) 90.dp else 94.dp).clickable { startActivity(Intent(this@MainActivity, IptvActivity::class.java)) }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                            Text("📺", fontSize = 32.sp)
                                            Column { Text("电视直播", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text("频道直播 · 收藏常看频道", style = MaterialTheme.typography.bodySmall) }
                                        }
                                    }
                                    Card(Modifier.fillMaxWidth().height(if (landscape) 90.dp else 94.dp).clickable { selectedTab = "搜索" }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                            Text("🧲", fontSize = 32.sp)
                                            Column { Text("磁力播放", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text("搜索 · 解析 · 下载 · 播放", style = MaterialTheme.typography.bodySmall) }
                                        }
                                    }
                                    Card(Modifier.fillMaxWidth().height(if (landscape) 90.dp else 94.dp).clickable { startActivity(Intent(this@MainActivity, NetworkHomeActivity::class.java)) }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                            Text("🌐", fontSize = 32.sp)
                                            Column { Text("网络播放", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text("浏览 · 搜索视频网站", style = MaterialTheme.typography.bodySmall) }
                                        }
                                    }
                                    Card(Modifier.fillMaxWidth().height(94.dp).clickable { startActivity(Intent(this@MainActivity, MovieHomeActivity::class.java)) }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                            Icon(Icons.Default.Movie, contentDescription = "影视播放", modifier = Modifier.size(34.dp), tint = Color(0xFF087F79))
                                            Column { Text("\u5f71\u89c6\u64ad\u653e", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text("\u641c\u7d22 \u00b7 \u63a8\u8350 \u00b7 \u6536\u85cf \u00b7 \u5386\u53f2", style = MaterialTheme.typography.bodySmall) }
                                        }
                                    }
                                }
                            }
                            }
                            "搜索结果" -> SearchResultsScreen(
                                page = pageNumber,
                                totalPages=sourcePages,
                                knownPages=pageUrls.keys.toSet(),
                                onJump={ number -> changePage(number,pageUrls[number].orEmpty()) },
                                nextAvailable = nextPage.isNotBlank(),
                                onPrevious = { changePage(pageNumber - 1, pageUrls[pageNumber - 1].orEmpty()) },
                                onNext = { changePage(pageNumber + 1, nextPage) },
                                keyword = activeQuery,
                                engine = activeProvider,
                                state = searchState,
                                message = searchMessage,
                                results = results,
                                onBack = { magnetWebView?.stopLoading(); selectedTab = "搜索" },
                                onRetry = ::beginSearch,
                                onOpenWeb = {
                                    showSearchBrowser = true
                                },
                                onCancel = {
                                    searchState = "idle"
                                    searchMessage = ""
                                    results.clear()
                                    magnetWebView?.stopLoading()
                                    selectedTab = "搜索"
                                },
                                onParse = { openTorrent(it, "parse") },
                                onDownload = { openTorrent(it, "download") }
                            )
                            "历史" -> HistoryScreen(onBack={ selectedTab="播放" }, onOpen={ kind,entry -> if(kind=="搜索") {keyword=entry.title;beginSearch()} else openTorrent(MagnetResult(entry.title,entry.source),"play") })
                            "播放" -> ManagedLibrary("播放列表", playbacks, "播放", { openTorrent(MagnetResult(it.title, it.source), "play") }, { reloadLibrary() })
                            "任务" -> ManagedLibrary("下载任务", downloads, "下载", { openTorrent(MagnetResult(it.title, it.source), "play") }, { reloadLibrary() })
                            "下载" -> { selectedTab = "任务" }
                            "收藏" -> ManagedLibrary("我的收藏", favorites, "收藏", { entry -> openTorrent(MagnetResult(entry.title, entry.source), if (entry.favoriteScope == "torrent") "parse" else "play") }, { reloadLibrary() })
                            else -> SearchHome(
                                keyword = keyword,
                                onKeywordChange = { keyword = it; error = "" },
                                onSearch = ::beginSearch,
                                selectedName = selectedName,
                                showEngineMenu = showEngineMenu,
                                onEngineMenu = { showEngineMenu = it },
                                builtIns = searchProviders,
                                onSelectEngine = { provider ->
                                    selectedName = provider.name
                                    selectedUrl = provider.homepage
                                    prefs.edit().putString("search-name", provider.name).putString("search-url", provider.homepage).apply()
                                    showEngineMenu = false
                                    // 搜索栏已有内容时，切换搜索引擎后立即用新引擎重新搜索。
                                    if (keyword.isNotBlank()) beginSearch()
                                },
                                onCustomEngine = { showEngineMenu = false; showCustomDialog = true },
                                recentSearches = HistoryStore.read(this@MainActivity, "搜索").map { it.title },
                                onChooseSearchHistory = { keyword = it; beginSearch() },
                                magnet = magnet,
                                onMagnetChange = { magnet = it; error = "" },
                                onParseMagnet = {
                                    val value = magnet.trim().replace("&amp;", "&", true)
                                    val normalized = normalizeMagnetUri(value)
                                    if (normalized != null) openTorrent(MagnetResult(magnetTitle(normalized), normalized), "parse")
                                    else error = "请粘贴包含 btih 信息的完整 magnet 链接。"
                                },
                                error = error
                            )
                        }

                        if (searchTrigger > 0 && !showSearchBrowser) AndroidView(
                            // A real viewport is required for form detection. Keep the renderer
                            // outside the content area, transparent, and out of accessibility.
                            modifier = Modifier.offset(x = (-10000).dp).size(360.dp, 640.dp).alpha(0f),
                            factory = { context ->
                                WebView(context).apply {
                                    fun scheduleDobtRetry(retryView: WebView?, rawUrl: String): Boolean {
                                        if (retryView == null) return false
                                        val providerHost = Uri.parse(searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty()).host.orEmpty()
                                        if (!providerHost.contains("mg.dobt.cc", true) || dobtPageRetries >= 2) return false
                                        dobtPageRetries++
                                        val retryUri = Uri.parse(rawUrl)
                                        val isWrapper = retryUri.host.equals("mg.dobt.cc", true)
                                        if (isWrapper) {
                                            dobtFrameNavigated = false
                                            firstPageLoad = true
                                            searchNeedsFormSubmit = true
                                        }
                                        searchComplete = false
                                        searchState = "loading"
                                        searchMessage = "搜索中"
                                        val headers = linkedMapOf("Referer" to "https://mg.dobt.cc/", "Origin" to "https://mg.dobt.cc")
                                        android.webkit.CookieManager.getInstance().getCookie("https://mg.dobt.cc/")
                                            ?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }
                                        val retryTarget = searchPageUrl
                                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                            if (searchPageUrl == retryTarget && !searchComplete) {
                                                if (isWrapper) retryView?.loadUrl(rawUrl) else retryView?.loadUrl(rawUrl, headers)
                                            }
                                        }, 1000L * dobtPageRetries)
                                        return true
                                    }
                                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                                    magnetWebView = this
                                    searchBridge = MagnetSearchBridge(onResource={ pageUrl, row -> runOnUiThread {
                                        if(pageUrl == magnetWebView?.url && !searchNavigationPending && row.optInt("page") == pageNumber && selectedTab=="搜索结果") {
                                            val link=normalizeMagnetUri(row.optString("source"))
                                            val identity=magnetIdentity(link.orEmpty())
                                            val index=results.indexOfFirst { magnetIdentity(it.magnet)==identity }
                                            if(index>=0) { val old=results[index];val foundBytes=row.optLong("bytes");val foundSize=row.optString("sizeText");val scrapedTitle=row.optString("title").takeIf { it.isNotBlank() && !it.startsWith("magnet:",true) };val oldTitle=old.title.takeIf { it.isNotBlank() && it != "待获取文件名" && !it.contains("格式待解析") && !it.equals("磁力链接",true) };results[index]=old.copy(title=oldTitle ?: scrapedTitle ?: old.title,bytes=foundBytes.takeIf { it>0L } ?: old.bytes,sizeText=foundSize.takeIf { it.isNotBlank() } ?: old.sizeText,type=row.optString("type","视频"),heat=row.optString("heat").ifBlank { old.heat },publishedAt=row.optString("publishedAt").ifBlank { old.publishedAt },format=row.optString("format").ifBlank { old.format },fileCount=row.optInt("fileCount").takeIf { it > 0 } ?: old.fileCount) }
                                        }
                                    } }, onPagination={ pageUrl, row -> runOnUiThread {
                                        if(pageUrl == magnetWebView?.url && debug) java.io.File(filesDir,"search-scan.json").writeText(row.toString())
                                        if(pageUrl == magnetWebView?.url && (!searchNavigationPending || row.optInt("page") == pageNumber) && !searchComplete) {
                                            if (searchNavigationPending) { searchNavigationPending = false; pendingSearchUrl = "" }
                                            scannerReady=row.optBoolean("complete")
                                            val observedTotal = row.optInt("totalPages")
                                            val next = row.optString("next")
                                            if (observedTotal > 0) sourcePages = maxOf(sourcePages, observedTotal)
                                            if (next.isNotBlank()) {
                                                // The source's next link is more reliable than a stale
                                                // advertised page count (dobt may report five pages and
                                                // still serve page six and beyond).
                                                pageUrls[pageNumber + 1] = next
                                                sourcePages = maxOf(sourcePages, pageNumber + 1)
                                            } else if (row.optBoolean("complete")) sourcePages = maxOf(sourcePages, pageNumber)
                                            row.optJSONArray("pages")?.let { array -> for(i in 0 until array.length()) {val link=array.getJSONObject(i);pageUrls[link.getInt("page")]=link.getString("url") } }
                                        }
                                     } }, onMagnet = { pageUrl, title, link, sourceMatched, resultPage ->
                                        runOnUiThread {
                                            val providerHost = Uri.parse(searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty()).host.orEmpty()
                                            val siteMatchedResults = providerHost.contains("mg.dobt.cc", true) || providerHost.contains("ciliduo.", true) || providerHost.contains("clg.im", true) || providerHost.contains("bdflixs.com", true) || providerHost.contains("pomo.mom", true) || providerHost.contains("hdzu.org", true)
                                            if (pageUrl == magnetWebView?.url && (!searchNavigationPending || resultPage == pageNumber) && !searchComplete && selectedTab == "搜索结果" && (siteMatchedResults || sourceMatched || isRelevantSearchTitle(activeQuery, title.ifBlank { magnetTitle(link) }))) {
                                                if (searchNavigationPending) { searchNavigationPending = false; pendingSearchUrl = "" }
                                                val name = title.ifBlank { magnetTitle(link) }
                                                if (results.none { magnetIdentity(it.magnet) == magnetIdentity(link) }) results.add(MagnetResult(name, link, format = detectResourceFormat(name, link)))
                                                searchState = "results"
                                                searchMessage = ""
                                            }
                                        }
                                    }, onPage = { pageUrl, url, next, pending, failures, resultPage -> runOnUiThread {
                                        if (pageUrl == magnetWebView?.url && resultPage == pageNumber && !searchComplete) {
                                            if (searchNavigationPending) { searchNavigationPending = false; pendingSearchUrl = "" }
                                            if (url.startsWith("http")) { pageUrls[pageNumber] = url; currentSearchUrl = url }
                                            nextPage = next
                                            searchMessage = if(pending>0) "搜索中" else if(failures>0 && results.isEmpty()) "搜索未完成" else ""
                                            val ticket=++completionTicket
                                            if(pending==0 && scannerReady && !searchNeedsFormSubmit) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                                if(ticket==completionTicket && !searchComplete) {
                                            searchComplete=true;searchState=if(results.isNotEmpty()) "results" else if(failures>0) "timeout" else "empty"
                                                }
                                            },1000)

                                        }
                                    } })
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.javaScriptCanOpenWindowsAutomatically = false
                                    settings.setSupportMultipleWindows(false)
                                    settings.loadsImagesAutomatically = false
                                    val searchHost = Uri.parse(searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty()).host.orEmpty()
                                    // The published CiliDuo intermediate page sends mobile browsers
                                    // to a parked address. Its desktop route leads to the live search.
                                    settings.userAgentString = if (searchHost.equals("ciliduo.org", true)) {
                                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                                    } else {
                                        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                                    }
                                    addJavascriptInterface(searchBridge!!, "FreeMagnetResults")
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                                            val selectedHost = Uri.parse(searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty()).host.orEmpty()
                                            if (selectedHost.equals("clg.im", ignoreCase = true) && !message.isNullOrBlank()) {
                                                searchMessage = message
                                            }
                                            result.confirm()
                                            return true
                                        }
                                        override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                                            result.cancel()
                                            return true
                                        }
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            if (newProgress >= 30) {
                                                scanForMagnets(view, activeQuery, searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty())
                                                if (firstPageLoad && searchNeedsFormSubmit &&
                                                    !isCiliduoAddressPage(searchHost, view?.url.orEmpty())) {
                                                    view?.evaluateJavascript("Boolean(document.querySelector('input[type=search],input[type=text]'))") { value ->
                                                        if (value == "true" && firstPageLoad) {
                                                            firstPageLoad = false
                                                            searchNeedsFormSubmit = false
                                                            injectSearch(view, activeQuery)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                            super.onPageStarted(view, url, favicon)
                                            if (matchesExpectedSearchNavigation(url)) {
                                                searchNavigationPending = false
                                                pendingSearchUrl = ""
                                                clgChallengeAttemptedUrl = ""
                                            }
                                            if (!url.isNullOrBlank() && url == hdzuRetryUrl) {
                                                hdzuRetryUrl = ""
                                                searchNeedsFormSubmit = false
                                            }
                                        }

                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                                            val url = request.url.toString()
                                            if (url.startsWith("magnet:", true)) {
                                                val normalized = normalizeMagnetUri(url)
                                                if (normalized != null) {
                                                    searchBridge?.onResultsFrom(view?.url.orEmpty(), org.json.JSONArray().put(org.json.JSONObject().put("title", magnetTitle(normalized)).put("source", normalized)).toString())
                                                }
                                                return true
                                            }
                                            return false
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            val selectedHost = Uri.parse(searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty()).host.orEmpty()
                                            if (selectedHost.equals("clg.im", ignoreCase = true)) {
                                                view?.evaluateJavascript("Boolean(document.querySelector('.challenge-c'))") { value ->
                                                    if (value != "true") {
                                                        if (clgChallengeAttemptedUrl == url.orEmpty()) clgChallengeAttemptedUrl = ""
                                                        return@evaluateJavascript
                                                    }
                                                    val challengeUrl = view.url.orEmpty()
                                                    if (challengeUrl != clgChallengeAttemptedUrl) {
                                                        clgChallengeAttemptedUrl = challengeUrl
                                                        searchMessage = "正在确认磁力狗访问并载入搜索页…"
                                                        view.evaluateJavascript("(function(){var b=document.querySelector('.challenge-c');if(b){b.click();return true}return false})()") { clicked ->
                                                            if (clicked != "true") searchMessage = "磁力狗访问确认未完成，请在当前网页点击“点击访问”。"
                                                        }
                                                    }
                                                }
                                            } else {
                                                view?.evaluateJavascript("(function(){var b=document.querySelector('.challenge-c');if(b){b.click();return true}return false})()") { value ->
                                                    if (value == "true") searchMessage = "网站要求确认访问，正在等待验证返回…"
                                                }
                                            }
                                            // The published destination may wrap its actual search
                                            // page in an iframe. Follow the observed frame URL rather
                                            // than assuming the destination keeps the same hostname.
                                            val isCiliduoSearch = selectedHost.equals("ciliduo.org", true)
                                            val isLegacyDobtWrapper = selectedHost.equals("mg.dobt.cc", true) &&
                                                Uri.parse(url.orEmpty()).host.equals("mg.dobt.cc", true)
                                            if ((isCiliduoSearch || isLegacyDobtWrapper) && !dobtFrameNavigated) {
                                                view?.evaluateJavascript(
                                                    """Array.from(document.querySelectorAll('iframe[src]'))
                                                        .filter(frame => /^https?:/.test(frame.src) &&
                                                            !/banner|advert|tracking|analytics|popunder/i.test(
                                                                [frame.id, frame.className, frame.title, frame.src].join(' ')))
                                                        .sort((first, second) =>
                                                            Number(new URL(second.src).searchParams.get('host') === location.host) -
                                                            Number(new URL(first.src).searchParams.get('host') === location.host))
                                                        .map(frame => frame.src)[0] || ''"""
                                                ) { value ->
                                                    val frame = runCatching { JSONArray("[$value]").optString(0) }.getOrDefault("")
                                                    if (frame.isNotBlank() && frame != url && !dobtFrameNavigated) {
                                                        dobtFrameNavigated = true
                                                        firstPageLoad = true
                                                        searchNeedsFormSubmit = true
                                                        val outer = Uri.parse(url.orEmpty())
                                                        val headers = linkedMapOf(
                                                            "Referer" to url.orEmpty(),
                                                            "Origin" to "${outer.scheme}://${outer.host}"
                                                        )
                                                        android.webkit.CookieManager.getInstance().getCookie(url.orEmpty())
                                                            ?.takeIf { it.isNotBlank() }
                                                            ?.let { headers["Cookie"] = it }
                                                        if (debug) java.io.File(filesDir, "search-web-error.json").writeText(
                                                            JSONObject().put("kind", "dobt-frame-navigation")
                                                                .put("hasCookie", headers.containsKey("Cookie"))
                                                                .put("hasReferer", headers.containsKey("Referer"))
                                                                .put("hasOrigin", headers.containsKey("Origin")).toString()
                                                        )
                                                        searchNavigationPending = true
                                                        pendingSearchUrl = frame
                                                        view.loadUrl(frame, headers)
                                                    }
                                                }
                                            }
                                            scanForMagnets(view, activeQuery, searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty(), force = true)
                                            if (firstPageLoad && searchNeedsFormSubmit &&
                                                !isCiliduoAddressPage(selectedHost, url.orEmpty())) {
                                                view?.evaluateJavascript("Boolean(document.querySelector('input[type=search],input[type=text]'))") { value ->
                                                    if (value == "true") {
                                                        firstPageLoad = false
                                                        searchNeedsFormSubmit = false
                                                        injectSearch(view, activeQuery)
                                                    }
                                                }
                                            } else if (searchState == "loading") {
                                                searchMessage = "搜索中"
                                            }
                                        }

                                        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: android.webkit.WebResourceError?) {
                                            super.onReceivedError(view, request, error)
                                            // 复用 WebView 后，快速翻页可能收到上一页被取消的导航错误，按 URL 过滤。
                                            val failingUrl = request?.url?.toString().orEmpty()
                                            if (failingUrl.isNotBlank() && failingUrl != searchPageUrl && failingUrl != view?.url.orEmpty()) return
                                            if (request?.isForMainFrame == true) {
                                                if (scheduleDobtRetry(view, request.url.toString())) {
                                                    if (debug) java.io.File(filesDir,"search-web-error.json").writeText(JSONObject().put("kind","dobt-retry").put("url",request.url.toString()).put("attempt",dobtPageRetries).put("error",error?.description?.toString().orEmpty()).toString())
                                                    return
                                                }
                                                runOnUiThread {
                                                    if (selectedTab != "搜索结果" ||
                                                        !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@runOnUiThread
                                                    if (debug) java.io.File(filesDir, "search-web-error.json").writeText(JSONObject().put("kind", "load").put("url", request.url.toString()).put("code", error?.errorCode ?: 0).put("description", error?.description?.toString().orEmpty()).toString())
                                                    searchState = if (results.isEmpty()) "error" else "results"
                                                    searchComplete=true;searchMessage = if (results.isEmpty()) "搜索未完成" else ""
                                                }
                                            }
                                        }
                                        override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: android.webkit.WebResourceResponse?) {
                                            val failingUrl = request?.url?.toString().orEmpty()
                                            if (failingUrl.isNotBlank() && failingUrl != searchPageUrl && failingUrl != view?.url.orEmpty()) return
                                            if (request?.isForMainFrame == true && selectedTab == "搜索结果" &&
                                                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                                val host = Uri.parse(searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty()).host.orEmpty()
                                                val status = response?.statusCode ?: 0
                                                if (host.contains("mg.dobt.cc", true) && (status == 408 || status == 429 || status in 500..599) && scheduleDobtRetry(view, request.url.toString())) {
                                                    if (debug) java.io.File(filesDir,"search-web-error.json").writeText(JSONObject().put("kind","dobt-http-retry").put("url",request.url.toString()).put("status",status).put("attempt",dobtPageRetries).toString())
                                                    return
                                                }
                                                if (host.contains("hdzu.org", true) && status == 403 && hdzuHttpRetries < 2) {
                                                    hdzuHttpRetries++
                                                    val retryUrl = request.url.toString()
                                                    hdzuRetryUrl = retryUrl
                                                    searchNeedsFormSubmit = true
                                                    if (debug) java.io.File(filesDir, "search-web-error.json").writeText(JSONObject().put("kind", "hdzu-http-retry").put("url", retryUrl).put("status", status).put("attempt", hdzuHttpRetries).toString())
                                                    val retryTarget = searchPageUrl
                                                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                                        if (searchPageUrl == retryTarget) view?.loadUrl(retryUrl)
                                                    }, 2000)
                                                    return
                                                }
                                                if (debug) java.io.File(filesDir, "search-web-error.json").writeText(JSONObject().put("kind", "http").put("url", request.url.toString()).put("status", response?.statusCode ?: 0).put("reason", response?.reasonPhrase.orEmpty()).toString())
                                                searchState = if (results.isEmpty()) "error" else "results"
                                                searchComplete=true;searchMessage = if (results.isEmpty()) "搜索未完成" else ""
                                            }
                                        }
                                    }
                                }
                            },
                            onRelease = { if (magnetWebView === it) magnetWebView = null; it.stopLoading(); it.removeJavascriptInterface("FreeMagnetResults"); it.destroy() }
                        )

                        // Compose may create AndroidView after this effect starts.
                        // Wait for the view instead of silently dropping the first search.
                        LaunchedEffect(searchTrigger, showSearchBrowser) {
                            if (searchTrigger > 0 && !showSearchBrowser) {
                                val requestedUrl = searchPageUrl
                                val target = if (Uri.parse(requestedUrl).host.equals("ciliduo.org", true)) {
                                    withContext(Dispatchers.IO) {
                                        CiliduoPublisher.resolvePublishedAddress(requestedUrl)
                                    } ?: requestedUrl
                                } else requestedUrl
                                if (requestedUrl != searchPageUrl) return@LaunchedEffect
                                if (target != requestedUrl) {
                                    searchPageUrl = target
                                    currentSearchUrl = target
                                }
                                repeat(40) {
                                    val view = magnetWebView
                                    if (view != null) {
                                        searchNavigationPending = true
                                        pendingSearchUrl = target
                                        view.stopLoading()
                                        view.loadUrl(target)
                                        return@LaunchedEffect
                                    }
                                    delay(50)
                                }
                                searchComplete = true
                                searchState = "error"
                                searchMessage = "搜索页面启动失败，请重试"
                            }
                        }

                        if (showSearchBrowser) Dialog(onDismissRequest = { showSearchBrowser = false }) {
                            Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = Color.White) {
                                Column {
                                    Button(onClick = { showSearchBrowser = false }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("关闭网页并返回搜索结果") }
                                    Text("可在此完成网站验证；磁力链接仍由应用提取。", Modifier.padding(8.dp))
                                    AndroidView(factory = { context ->
                                        WebView(context).apply {
                                            settings.javaScriptEnabled = true
                                            settings.domStorageEnabled = true
                                            settings.userAgentString = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                                            addJavascriptInterface(MagnetSearchBridge(onMagnet = { _, title, link, _, _ -> runOnUiThread {
                                                if (results.none { it.magnet == link }) results.add(MagnetResult(title, link))
                                                searchState = "results"
                                            } }), "FreeMagnetResults")
                                            webViewClient = object : WebViewClient() {
                                                override fun onPageFinished(view: WebView?, url: String?) {
                                                    scanForMagnets(view, activeQuery, searchProviders.firstOrNull { it.name == activeProvider }?.homepage.orEmpty(), force = true)
                                                    if (searchNeedsFormSubmit) view?.evaluateJavascript("Boolean(document.querySelector('input[type=search],input[type=text]'))") { present ->
                                                        if (present == "true") { searchNeedsFormSubmit = false; injectSearch(view, activeQuery) }
                                                    }
                                                }
                                            }
                                            loadUrl(currentSearchUrl)
                                        }
                                    }, modifier = Modifier.weight(1f).fillMaxWidth(), onRelease = { it.destroy() })
                                }
                            }
                        }

                    }
                }

                if (error.isNotBlank() && selectedTab != "搜索") {
                    LaunchedEffect(error) { error = "" }
                }
                availableUpdate?.let { update ->
                    AlertDialog(
                        onDismissRequest = { availableUpdate = null },
                        title = { Text("发现 OmniPlayer 新版本 ${update.version}") },
                        text = { Text(buildString { append("更新包下载后会打开系统安装确认页；应用设置和已下载文件会保留。"); if (update.notes.isNotBlank()) { append("\n\n更新说明：\n"); append(update.notes.take(1800)) } }) },
                        confirmButton = { TextButton(onClick = {
                            updateScope.launch(Dispatchers.IO) { runCatching { AppUpdater.enqueue(this@MainActivity, update) } }
                            availableUpdate = null
                        }) { Text("下载并更新") } },
                        dismissButton = { TextButton(onClick = { availableUpdate = null }) { Text("稍后") } }
                    )
                }

            }
        }
        inbound?.let { openTorrent(MagnetResult(magnetTitle(it), it), intent.getStringExtra("mode") ?: "parse") }
        if (debug) intent.getStringExtra("test-torrent-url")?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let {
            openTorrent(MagnetResult(intent.getStringExtra("title").orEmpty(), it), intent.getStringExtra("mode") ?: "parse")
        }
    }

    private fun injectSearch(view: WebView?, query: String) {
        val quoted = JSONObject.quote(query)
        val script = """(function() {
            const query = $quoted;
            let attempts = 0;
            const timer = setInterval(function() {
                if (++attempts > 50) { clearInterval(timer); return; }
                const input = [...document.querySelectorAll(
                    'input[type=search],input[name=q],input[name=k],input[name=keyword],input[name=title],input[type=text]'
                )].find(element => element.offsetWidth > 0 && !element.disabled);
                if (!input) return;
                const form = input.form;
                // Some publisher pages use an unnamed input and build the search
                // address in onSubmit. Native form submission would send /search?.
                if (form && !input.name && form.hasAttribute('onsubmit') &&
                    typeof window.onSubmit !== 'function') return;
                const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
                setter.call(input, query);
                input.dispatchEvent(new Event('input', {bubbles: true}));
                input.dispatchEvent(new Event('change', {bubbles: true}));
                if (input.value !== query) return;
                clearInterval(timer);
                const button = form && form.querySelector(
                    'button[type=submit],input[type=submit],button[lay-submit],button:not([type])'
                );
                if (button) button.click();
                else if (form) {
                    if (form.requestSubmit) form.requestSubmit();
                    else form.submit();
                } else input.dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}));
            }, 250);
        })()"""
        view?.evaluateJavascript(script, null)
    }

    private fun scanForMagnets(view: WebView?, query: String, providerUrl: String, force: Boolean = false) {
        if (view == null) return
        val currentUrl = view.url.orEmpty()
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && currentUrl == lastScanUrl && now - lastScanAt < 800L) return
        lastScanUrl = currentUrl
        lastScanAt = now
        val quotedQuery = JSONObject.quote(query)
        val quotedProvider = JSONObject.quote(Uri.parse(providerUrl).host.orEmpty())
        val template = magnetScanScript ?: assets.open("magnet-search.js").bufferedReader().use { it.readText() }.also { magnetScanScript = it }
        val script = template.replace("__QUERY_JSON__", quotedQuery).replace("__PROVIDER_JSON__", quotedProvider)
        view.evaluateJavascript(script, null)
    }
    private fun openTorrent(item: MagnetResult, mode: String) {
        lifecycleScope.launch {
            (application as OmniPlayerApplication).awaitStorageBootstrap()
            initializeTorrentTasks()
            startActivity(Intent(this@MainActivity, PlayerActivity::class.java)
                .putExtra("source", item.magnet)
                .putExtra("title", item.title)
                .putExtra("mode", mode))
        }
    }

    private fun isMagnet(value: String) = normalizeMagnetUri(value) != null

    override fun onDestroy() {
        magnetWebView?.apply {
            stopLoading()
            removeJavascriptInterface("FreeMagnetResults")
            loadUrl("about:blank")
            clearHistory()
            removeAllViews()
            destroy()
        }
        magnetWebView = null
        super.onDestroy()
    }
}
