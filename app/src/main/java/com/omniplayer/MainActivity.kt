package com.omniplayer
import com.omniplayer.core.*
import com.omniplayer.core.ui.OmniBottomNavigation
import com.omniplayer.core.ui.OmniNavigationItem
import com.omniplayer.core.ui.OmniNavigationIcons
import com.omniplayer.core.ui.useDarkSystemBarIconsOnEdgeToEdge
import com.omniplayer.live.*
import com.omniplayer.magnet.*
import com.omniplayer.magnet.search.PublishedSearchRouteResolver
import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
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
import androidx.webkit.ProxyController
import androidx.webkit.ProxyConfig
import androidx.webkit.WebViewFeature
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Language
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

internal val ink = Color(0xFF14202B)
internal val teal = Color(0xFF087F79)
private const val PREFS_NAME = "player-settings"

private fun <T> SnapshotStateList<T>.replaceIfChanged(rows: List<T>) {
    if (toList() == rows) return
    clear()
    addAll(rows)
}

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

    private var activeSearchProfile: SearchProviderProfile? = null
    private val searchRetryAttempts = mutableMapOf<String, Int>()
    private var followedSearchFrame = false

    // 缓存扫描脚本，避免每次注入都读取资源文件。
    private var magnetScanScript: String? = null
    private var lastScanUrl = ""
    private var lastScanAt = 0L
    private var magnetSearchSession = 0L
    // 丢弃 WebView 导航前一页的扫描回调。
    private var searchNavigationPending = false
    private var pendingSearchUrl = ""

    private fun matchesExpectedSearchNavigation(rawUrl: String?): Boolean {
        val expected = pendingSearchUrl
        val actual = rawUrl.orEmpty()
        if (expected.isBlank() || actual.isBlank()) return false
        if (actual == expected) return true
        val expectedHost = Uri.parse(expected).host.orEmpty().lowercase().removePrefix("www.")
        val actualHost = Uri.parse(actual).host.orEmpty().lowercase().removePrefix("www.")
        return actualHost.isNotBlank() && (
            expectedHost == actualHost || activeSearchProfile?.matchesHost(actualHost) == true
        )
    }

    private fun isPublishedRoutePage(url: String?): Boolean {
        val host = Uri.parse(url.orEmpty()).host
        return activeSearchProfile?.let { profile ->
            profile.resolvePublishedRoute && profile.routeHosts.any { it.equals(host, true) }
        } == true
    }

    private suspend fun initializeTorrentTasks() = withContext(Dispatchers.IO) {
        if (!torrentTasksReady) {
            // 恢复任务会解析任务 JSON、校正目录并检查文件系统。
            // 第二次启动数据较多，须离开主线程，避免首帧卡顿。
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
        FeatureDownloadDirectories.ensureDefaults(this)
        useDarkSystemBarIconsOnEdgeToEdge()
        UpdateInstallNotice.clear(this)
        if (savedInstanceState == null) PendingUpdateInstaller.resetForAppLaunch()
        hadAllFilesAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        val inbound = intent?.data?.takeIf { it.scheme.equals("magnet", true) || it.scheme.equals("ed2k", true) }
            ?.toString()?.let(::normalizeP2pResourceUri)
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
                    delay(1_500L)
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
                val selectableSearchProviders = SearchEngineStore.selectable(this@MainActivity, searchProviders)
                val storedSearchName = requestedEngine ?: prefs.getString("search-name", null)
                val storedProvider = selectableSearchProviders.firstOrNull { provider -> provider.name == storedSearchName || (requestedEngine != null && SearchEngineStore.profile(this@MainActivity, provider)?.matchesHost(requestedEngine) == true) }
                val storedCustomIsValid = (storedSearchName == customName && (customUrl.startsWith("https://") || customUrl.startsWith("http://"))) &&
                    selectableSearchProviders.any { it.name == customName }
                var selectedName by remember { mutableStateOf(storedProvider?.name ?: if (storedCustomIsValid) customName else selectableSearchProviders.firstOrNull()?.name.orEmpty()) }
                var selectedUrl by remember { mutableStateOf(storedProvider?.homepage ?: if (storedCustomIsValid) customUrl else selectableSearchProviders.firstOrNull()?.homepage.orEmpty()) }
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
                var automaticSearchRetryCount by remember { mutableIntStateOf(0) }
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
                            downloads.replaceIfChanged(snapshot.first)
                            favorites.replaceIfChanged(snapshot.second)
                            playbacks.replaceIfChanged(snapshot.third)
                        } finally {
                            reloadingLibrary.set(false)
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    try {
                        (application as OmniPlayerApplication).awaitStorageBootstrap()
                        val updateState = SettingsStore.prefs(this@MainActivity).getString("update-state", "")
                        if (updateState == "queued" || updateState == "downloading") AppUpdater.resume(this@MainActivity)
                        initializeTorrentTasks()
                        startupReady = true
                        startupInitializedForTest = true
                    } catch (error: CancellationException) {
                        throw error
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
                        val hash = Regex("(?i)xt=urn:btih:([0-9a-f]{40})").find(result.magnet)?.groupValues?.get(1)?.lowercase()
                            ?: Ed2kLink.parse(result.magnet)?.hash ?: return@forEachIndexed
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
                            if (requestedEngine == null) {
                            searchProviders = SearchEngineStore.load(this@MainActivity)
                            val selectable = SearchEngineStore.selectable(this@MainActivity, searchProviders)
                            val savedName = prefs.getString("search-name", null)
                            val selected = selectable.firstOrNull { it.name == savedName } ?: selectable.firstOrNull()
                            selectedName = selected?.name.orEmpty()
                            selectedUrl = selected?.homepage.orEmpty()
                            if (selected != null && selected.name != savedName) SearchEngineStore.select(this@MainActivity, selected)
                            }
                            customName = prefs.getString("custom-name", "自定义搜索") ?: "自定义搜索"
                            customUrl = prefs.getString("custom-url", "") ?: ""
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                LaunchedEffect(startupReady, selectedTab) {
                    if (!startupReady) return@LaunchedEffect
                    val tab = selectedTab
                    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        when (tab) {
                            "任务", "播放", "下载", "收藏" -> while (true) {
                                reloadLibrary()
                                delay(1_500L)
                            }
                            "搜索结果" -> while (true) {
                                syncSearchResultSizes()
                                delay(1_500L)
                            }
                            else -> Unit
                        }
                    }
                }

                LaunchedEffect(searchTrigger) {
                    if (searchTrigger == 0) return@LaunchedEffect
                    var activeMillis = 0L
                    while (activeMillis < 90_000L) {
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

                fun beginSearch(automaticRetry: Boolean = false) {
                    val q = keyword.trim()
                    if (q.isEmpty()) {
                        error = "先输入要搜索的关键词"
                        return
                    }
                    if (searchProviders.none { it.name == selectedName && it.enabled && it.available != false }) {
                        error = "当前没有可用搜索引擎，请刷新或启用一个搜索引擎"
                        return
                    }
                    if (automaticRetry) automaticSearchRetryCount++ else {
                        automaticSearchRetryCount = 0
                        HistoryStore.record(this@MainActivity,"搜索",HistoryEntry(q,q,System.currentTimeMillis()))
                    }
                    focus.clearFocus()
                    error = ""
                    completionTicket++
                    magnetSearchSession++
                    sourcePages=0;searchComplete=false;scannerReady=false;pageNumber = 1; nextPage = ""; pageUrls.clear(); pageCache.clear(); pageNext.clear()
                    searchRetryAttempts.clear(); followedSearchFrame = false
                    results.clear()
                    selectedTab = "搜索结果"
                    searchState = "loading"
                    searchMessage = "搜索中"
                    activeQuery = q
                    activeProvider = selectedName
                    val provider = searchProviders.firstOrNull { it.name == selectedName }
                    activeSearchProfile = provider?.let { SearchEngineStore.profile(this@MainActivity, it) }
                    val template = provider?.queryUrl ?: selectedUrl.takeIf { it.contains("%s") }
                    currentSearchUrl = template?.replace("%s", URLEncoder.encode(q, "UTF-8")) ?: selectedUrl
                    searchNeedsFormSubmit = template == null
                    searchPageUrl = currentSearchUrl
                    pendingSearchUrl = searchPageUrl
                    searchNavigationPending = true
                    firstPageLoad = true
                    searchTrigger++
                }

                LaunchedEffect(searchComplete, searchState, results.size, automaticSearchRetryCount) {
                    if (!searchComplete || results.isNotEmpty() || automaticSearchRetryCount >= 2 ||
                        searchState !in setOf("empty", "timeout", "error") || searchTrigger == 0) return@LaunchedEffect
                    val query = activeQuery
                    delay(900L * (automaticSearchRetryCount + 1))
                    if (searchComplete && results.isEmpty() && activeQuery == query && automaticSearchRetryCount < 2) {
                        beginSearch(automaticRetry = true)
                    }
                }

                LaunchedEffect(Unit) {
                    if (selectedTab != "搜索结果" || activeQuery.isNotBlank() || !requestedQuery.isNullOrBlank()) return@LaunchedEffect
                    val saved = getSharedPreferences("magnet-search-session", MODE_PRIVATE)
                        .getString("active-results", null) ?: return@LaunchedEffect
                    runCatching {
                        val snapshot = JSONObject(saved)
                        activeQuery = snapshot.optString("query")
                        activeProvider = snapshot.optString("provider")
                        pageNumber = snapshot.optInt("page", 1).coerceAtLeast(1)
                        sourcePages = snapshot.optInt("totalPages", 0)
                        nextPage = snapshot.optString("next")
                        searchState = snapshot.optString("state", "results")
                        searchMessage = snapshot.optString("message")
                        searchComplete = snapshot.optBoolean("complete", true)
                        val provider = searchProviders.firstOrNull { it.name == activeProvider }
                        if (provider != null) {
                            selectedName = provider.name
                            selectedUrl = provider.homepage
                            activeSearchProfile = SearchEngineStore.profile(this@MainActivity, provider)
                        }
                        val rows = snapshot.optJSONArray("results") ?: JSONArray()
                        for (index in 0 until rows.length()) {
                            val row = rows.optJSONObject(index) ?: continue
                            results.add(MagnetResult(
                                row.optString("title"), row.optString("magnet"), row.optLong("bytes"),
                                row.optString("sizeText"), row.optString("type", "视频"), row.optString("heat"),
                                row.optString("publishedAt"), row.optString("format"), row.optInt("fileCount")
                            ))
                        }
                    }.onFailure { android.util.Log.w("OmniPlayer", "Unable to restore magnet search results", it) }
                }

                fun changePage(number: Int, url: String) {
                    if (url.isBlank() || number < 1) return
                    pageCache[pageNumber] = results.toList(); pageNext[pageNumber] = nextPage
                    pageNumber = number; nextPage = pageNext[number].orEmpty()
                    searchRetryAttempts.clear(); followedSearchFrame = false
                    results.clear(); results.addAll(pageCache[number].orEmpty())
                    pageUrls[number] = url
                    firstPageLoad = false; searchNeedsFormSubmit = false
                    searchState = if (results.isEmpty()) "loading" else "results"
                    searchComplete = false; scannerReady = false; searchMessage = "搜索中"
                    if (url.startsWith("javascript:", ignoreCase = true) || activeSearchProfile?.nativePagination == true) {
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
                        }, 90_000L)
                    } else {
                        currentSearchUrl = url; searchPageUrl = url
                        pendingSearchUrl = url
                        searchNavigationPending = true
                        searchTrigger++
                    }
                }

                LaunchedEffect(Unit) { if (!requestedQuery.isNullOrBlank()) beginSearch() }
                LaunchedEffect(searchState, results.toList(), pageNumber, nextPage, sourcePages, searchComplete) {
                    if (activeQuery.isNotBlank()) {
                        delay(350L)
                        val rows = JSONArray()
                        results.take(500).forEach { result -> rows.put(JSONObject()
                            .put("title", result.title).put("magnet", result.magnet).put("bytes", result.bytes)
                            .put("sizeText", result.sizeText).put("type", result.type).put("heat", result.heat)
                            .put("publishedAt", result.publishedAt).put("format", result.format).put("fileCount", result.fileCount)) }
                        getSharedPreferences("magnet-search-session", MODE_PRIVATE).edit().putString("active-results",
                            JSONObject().put("query", activeQuery).put("provider", activeProvider).put("page", pageNumber)
                                .put("totalPages", sourcePages).put("next", nextPage).put("complete", searchComplete)
                                .put("state", searchState).put("message", searchMessage).put("results", rows).toString()
                        ).apply()
                    }
                    if (debug && searchTrigger > 0) {
                        val rows = JSONArray()
                        results.forEach { rows.put(JSONObject().put("title", it.title).put("magnet", it.magnet).put("bytes",it.bytes).put("sizeText",it.sizeText).put("type",it.type).put("heat",it.heat).put("publishedAt",it.publishedAt).put("format",it.format).put("fileCount",it.fileCount)) }
                        java.io.File(filesDir, "search-check.json").writeText(JSONObject().put("engine", activeProvider)
                            .put("page", pageNumber).put("totalPages",sourcePages).put("complete",searchComplete).put("next", nextPage).put("query", activeQuery).put("state", searchState).put("message", searchMessage).put("results", rows)
                            .put("webUrl", magnetWebView?.url.orEmpty()).put("webTitle", magnetWebView?.title.orEmpty())
                            .put("webProgress", magnetWebView?.progress ?: 0)
                            .put("navigationPending", searchNavigationPending).put("pendingUrl", pendingSearchUrl)
                            .put("automaticRetries", automaticSearchRetryCount).toString())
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
                            title = { Text(if (selectedTab == "搜索结果") "搜索结果（$activeProvider）" else "磁力播放", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
                            navigationIcon = { IconButton(onClick = { if (selectedTab == "搜索结果") selectedTab = "搜索" else selectedTab = "门户" }) { Icon(Icons.Default.ArrowBack, if (selectedTab == "搜索结果") "返回搜索" else "返回主页") } },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = canvas),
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
                                if (landscape) Row(
                                    Modifier.weight(1f).fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    HomeFeatureCard("电视直播", Icons.Default.Tv, teal, Modifier.weight(1f).height(132.dp), compact = true) { startActivity(Intent(this@MainActivity, IptvActivity::class.java)) }
                                    HomeFeatureCard("磁力播放", null, Color(0xFF7B61A8), Modifier.weight(1f).height(132.dp), compact = true, symbol = "🧲") { selectedTab = "搜索" }
                                    HomeFeatureCard("网站播放", Icons.Default.Language, Color(0xFF2878A8), Modifier.weight(1f).height(132.dp), compact = true) { startActivity(Intent(this@MainActivity, NetworkHomeActivity::class.java)) }
                                    HomeFeatureCard("影视播放", Icons.Default.Movie, Color(0xFFB46B2A), Modifier.weight(1f).height(132.dp), compact = true) { startActivity(Intent(this@MainActivity, MovieHomeActivity::class.java)) }
                                }
                                else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        HomeFeatureCard("电视直播", Icons.Default.Tv, teal, Modifier.weight(1f).height(136.dp)) { startActivity(Intent(this@MainActivity, IptvActivity::class.java)) }
                                        HomeFeatureCard("磁力播放", null, Color(0xFF7B61A8), Modifier.weight(1f).height(136.dp), symbol = "🧲") { selectedTab = "搜索" }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        HomeFeatureCard("网站播放", Icons.Default.Language, Color(0xFF2878A8), Modifier.weight(1f).height(136.dp)) { startActivity(Intent(this@MainActivity, NetworkHomeActivity::class.java)) }
                                        HomeFeatureCard("影视播放", Icons.Default.Movie, Color(0xFFB46B2A), Modifier.weight(1f).height(136.dp)) { startActivity(Intent(this@MainActivity, MovieHomeActivity::class.java)) }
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
                            "历史" -> HistoryScreen(onOpen={ kind,entry -> if(kind=="搜索") {keyword=entry.title;beginSearch()} else openTorrent(MagnetResult(entry.title,entry.source),"play") })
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
                                builtIns = SearchEngineStore.selectable(this@MainActivity, searchProviders),
                                onSelectEngine = { provider ->
                                    selectedName = provider.name
                                    selectedUrl = provider.homepage
                                    SearchEngineStore.select(this@MainActivity, provider)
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
                                    val normalized = normalizeP2pResourceUri(value)
                                    if (normalized != null) openTorrent(MagnetResult(magnetTitle(normalized), normalized), "parse")
                                    else error = "请粘贴有效的 magnet 或 ed2k 文件链接"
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
                                    fun scheduleSearchRetry(retryView: WebView?, rawUrl: String, status: Int? = null, networkError: Boolean = false): Boolean {
                                        val view = retryView ?: return false
                                        val profile = activeSearchProfile ?: return false
                                        val policy = profile.retryPolicies.firstOrNull { candidate ->
                                            if (networkError) candidate.networkErrors else status != null && status in candidate.statuses
                                        } ?: return false
                                        val key = "${profile.provider.homepage}|$rawUrl|${status ?: "network"}"
                                        val attempts = searchRetryAttempts[key] ?: 0
                                        if (attempts >= policy.attempts) return false
                                        val attempt = attempts + 1
                                        searchRetryAttempts[key] = attempt
                                        if (policy.submitSearchAgain) {
                                            firstPageLoad = true
                                            searchNeedsFormSubmit = true
                                        }
                                        searchComplete = false
                                        searchState = "loading"
                                        searchMessage = "搜索中"
                                        val headers = linkedMapOf<String, String>()
                                        val referer = when (policy.referer) {
                                            "same-origin" -> runCatching {
                                                val address = Uri.parse(rawUrl)
                                                "${address.scheme}://${address.host}/"
                                            }.getOrNull()
                                            else -> policy.referer
                                        }
                                        if (!referer.isNullOrBlank()) {
                                            headers["Referer"] = referer
                                            val address = Uri.parse(referer)
                                            headers["Origin"] = "${address.scheme}://${address.host}"
                                        }
                                        if (policy.useCookies) android.webkit.CookieManager.getInstance().getCookie(rawUrl)
                                            ?.takeIf(String::isNotBlank)?.let { headers["Cookie"] = it }
                                        val retryTarget = searchPageUrl
                                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                            if (searchPageUrl == retryTarget && !searchComplete) {
                                                if (headers.isEmpty()) view.loadUrl(rawUrl) else view.loadUrl(rawUrl, headers)
                                            }
                                        }, policy.delayMs.coerceAtLeast(100L) * attempt)
                                        return true
                                    }
                                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                                    magnetWebView = this
                                    searchBridge = MagnetSearchBridge(onResource={ pageUrl, row -> runOnUiThread {
                                        if(pageUrl == magnetWebView?.url && !isPendingPreSearchPage(pageUrl) && !searchNavigationPending && row.optInt("page") == pageNumber && selectedTab=="搜索结果") {
                                            val link=normalizeP2pResourceUri(row.optString("source"))
                                            val identity=magnetIdentity(link.orEmpty())
                                            val index=results.indexOfFirst { magnetIdentity(it.magnet)==identity }
                                            if(index>=0) { val old=results[index]; val foundBytes=row.optLong("bytes"); val foundSize=row.optString("sizeText"); val scrapedTitle=row.optString("title").takeIf(::isUsefulMagnetResultTitle); val oldTitle=old.title.takeIf(::isUsefulMagnetResultTitle); results[index]=old.copy(title=oldTitle ?: scrapedTitle ?: magnetTitle(old.magnet), bytes=foundBytes.takeIf { it>0L } ?: old.bytes, sizeText=foundSize.takeIf { it.isNotBlank() } ?: old.sizeText, type=row.optString("type","视频"), heat=row.optString("heat").ifBlank { old.heat }, publishedAt=row.optString("publishedAt").ifBlank { old.publishedAt }, format=row.optString("format").ifBlank { old.format }, fileCount=row.optInt("fileCount").takeIf { it > 0 } ?: old.fileCount) }
                                        }
                                    } }, onPagination={ pageUrl, row -> runOnUiThread {
                                        if(pageUrl == magnetWebView?.url && debug) java.io.File(filesDir,"search-scan.json").writeText(row.toString())
                                        if(pageUrl == magnetWebView?.url && !isPendingPreSearchPage(pageUrl) && (!searchNavigationPending || row.optInt("page") == pageNumber) && !searchComplete) {
                                            if (searchNavigationPending) { searchNavigationPending = false; pendingSearchUrl = "" }
                                            scannerReady=row.optBoolean("complete")
                                            val observedTotal = row.optInt("totalPages")
                                            val next = row.optString("next")
                                            if (observedTotal > 0) sourcePages = maxOf(sourcePages, observedTotal)
                                            if (next.isNotBlank()) {
                                                // The source's next link is more reliable than a stale
                                                // advertised page count can be stale while
                                                // still serve page six and beyond).
                                                pageUrls[pageNumber + 1] = next
                                                sourcePages = maxOf(sourcePages, pageNumber + 1)
                                            } else if (row.optBoolean("complete")) sourcePages = maxOf(sourcePages, pageNumber)
                                            row.optJSONArray("pages")?.let { array -> for(i in 0 until array.length()) {val link=array.getJSONObject(i);pageUrls[link.getInt("page")]=link.getString("url") } }
                                        }
                                     } }, onMagnet = { pageUrl, title, link, sourceMatched, resultPage ->
                                        runOnUiThread {
                                            if (debug) android.util.Log.i(
                                                "MagnetSearchCandidate",
                                                "title=$title sourceMatched=$sourceMatched useful=${isUsefulMagnetResultTitle(title)} relevant=${isRelevantSearchTitle(activeQuery, title)} page=$resultPage current=$pageNumber urlMatches=${pageUrl == magnetWebView?.url}"
                                            )
                                            if (pageUrl == magnetWebView?.url && !isPendingPreSearchPage(pageUrl) && (!searchNavigationPending || resultPage == pageNumber) && !searchComplete && selectedTab == "搜索结果" && isUsefulMagnetResultTitle(title) && isRelevantSearchTitle(activeQuery, title)) {
                                                if (searchNavigationPending) { searchNavigationPending = false; pendingSearchUrl = "" }
                                                val name = title.takeIf(::isUsefulMagnetResultTitle) ?: magnetTitle(link)
                                                if (results.none { magnetIdentity(it.magnet) == magnetIdentity(link) }) {
                                                    completionTicket++
                                                    results.add(MagnetResult(name, link, format = detectResourceFormat(name, link)))
                                                }
                                                searchState = "results"
                                                searchMessage = ""
                                            }
                                        }
                                    }, onPage = { pageUrl, url, next, pending, failures, resultPage -> runOnUiThread {
                                        if (pageUrl == magnetWebView?.url && !isPendingPreSearchPage(pageUrl) && resultPage == pageNumber && !searchComplete) {
                                            if (searchNavigationPending) { searchNavigationPending = false; pendingSearchUrl = "" }
                                            if (url.startsWith("http")) { pageUrls[pageNumber] = url; currentSearchUrl = url }
                                            nextPage = next
                                            searchMessage = if (pending > 0) "搜索中" else if (failures > 0 && results.isEmpty()) "搜索未完成" else ""
                                            val ticket=++completionTicket
                                            if(pending==0 && scannerReady && !searchNeedsFormSubmit) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                                if(ticket==completionTicket && !searchComplete) {
                                            searchComplete=true;searchState=if(results.isNotEmpty()) "results" else if(failures>0) "timeout" else "empty"
                                                }
                                            }, if (results.isEmpty()) 2500L else 1000L)

                                        }
                                    } }, onSearchSubmittedCallback = { submittedUrl -> runOnUiThread {
                                        if (searchNavigationPending && submittedUrl == magnetWebView?.url && selectedTab == "搜索结果") {
                                            searchNavigationPending = false
                                            pendingSearchUrl = ""
                                            scanForMagnets(magnetWebView, activeQuery, activeSearchProfile, force = true)
                                        }
                                    } })
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.javaScriptCanOpenWindowsAutomatically = false
                                    settings.setSupportMultipleWindows(false)
                                    settings.loadsImagesAutomatically = false
                                    settings.userAgentString = if (activeSearchProfile?.desktopUserAgent == true) {
                                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                                    } else {
                                        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                                    }
                                    addJavascriptInterface(searchBridge!!, "FreeMagnetResults")
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                                            if (!message.isNullOrBlank()) searchMessage = message
                                            result.confirm()
                                            return true
                                        }
                                        override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                                            result.cancel()
                                            return true
                                        }
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            if (newProgress < 30) return
                                            scanForMagnets(view, activeQuery, activeSearchProfile)
                                            if (firstPageLoad && searchNeedsFormSubmit && !isPublishedRoutePage(view?.url)) {
                                                view?.evaluateJavascript(searchInputPresenceScript()) { present ->
                                                    if (present == "true" && firstPageLoad) {
                                                        firstPageLoad = false
                                                        searchNeedsFormSubmit = false
                                                        injectSearch(view, activeQuery, activeSearchProfile)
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
                                            }
                                        }
                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                                            val url = request.url.toString()
                                            if (url.startsWith("magnet:", true) || url.startsWith("ed2k:", true)) {
                                                val normalized = normalizeP2pResourceUri(url)
                                                if (normalized != null) {
                                                    searchBridge?.onResultsFrom(view?.url.orEmpty(), org.json.JSONArray().put(org.json.JSONObject().put("title", magnetTitle(normalized)).put("source", normalized)).toString())
                                                }
                                                return true
                                            }
                                            return false
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            val profile = activeSearchProfile
                                            if (profile?.challengeSelectors?.isNotEmpty() == true) {
                                                val selectors = JSONObject.quote(profile.challengeSelectors.joinToString(","))
                                                view?.evaluateJavascript("(function(){var b=document.querySelector($selectors);if(b){b.click();return true}return false})()") { clicked ->
                                                    if (clicked == "true") searchMessage = "正在等待网站验证完成"
                                                }
                                            }
                                            if (profile?.frameSelectors?.isNotEmpty() == true && !followedSearchFrame) {
                                                val selectors = JSONArray(profile.frameSelectors).toString()
                                                view?.evaluateJavascript(
                                                    """(function(){var s=$selectors;return Array.from(document.querySelectorAll(s.join(',')))
                                                        .filter(f=>/^https?:/.test(f.src)&&!/banner|advert|tracking|analytics|popunder/i.test([f.id,f.className,f.title,f.src].join(' ')))
                                                        .map(f=>f.src)[0]||''})()"""
                                                ) { value ->
                                                    val frame = runCatching { JSONArray("[$value]").optString(0) }.getOrDefault("")
                                                    if (frame.isNotBlank() && frame != url && !followedSearchFrame) {
                                                        followedSearchFrame = true
                                                        firstPageLoad = true
                                                        searchNeedsFormSubmit = true
                                                        val outer = Uri.parse(url.orEmpty())
                                                        val headers = linkedMapOf(
                                                            "Referer" to url.orEmpty(),
                                                            "Origin" to "${outer.scheme}://${outer.host}"
                                                        )
                                                        searchNavigationPending = true
                                                        pendingSearchUrl = frame
                                                        view.loadUrl(frame, headers)
                                                    }
                                                }
                                            }
                                            scanForMagnets(view, activeQuery, profile, force = true)
                                            if (firstPageLoad && searchNeedsFormSubmit && !isPublishedRoutePage(url)) {
                                                view?.evaluateJavascript(searchInputPresenceScript()) { present ->
                                                    if (present == "true") {
                                                        firstPageLoad = false
                                                        searchNeedsFormSubmit = false
                                                        injectSearch(view, activeQuery, profile)
                                                    }
                                                }
                                            } else if (searchState == "loading") {
                                                searchMessage = "搜索中"
                                            }
                                        }
                                        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: android.webkit.WebResourceError?) {
                                            super.onReceivedError(view, request, error)
                                            val failingUrl = request?.url?.toString().orEmpty()
                                            if (failingUrl.isNotBlank() && failingUrl != searchPageUrl && failingUrl != view?.url.orEmpty()) return
                                            if (request?.isForMainFrame == true) {
                                                if (scheduleSearchRetry(view, failingUrl, networkError = true)) {
                                                    if (debug) java.io.File(filesDir, "search-web-error.json").writeText(
                                                        JSONObject().put("kind", "network-retry").put("url", failingUrl).put("description", error?.description?.toString().orEmpty()).toString()
                                                    )
                                                    return
                                                }
                                                runOnUiThread {
                                                    if (selectedTab != "搜索结果" ||
                                                        !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@runOnUiThread
                                                    if (debug) java.io.File(filesDir, "search-web-error.json").writeText(JSONObject().put("kind", "load").put("url", failingUrl).put("code", error?.errorCode ?: 0).put("description", error?.description?.toString().orEmpty()).toString())
                                                    searchState = if (results.isEmpty()) "error" else "results"
                                                    searchComplete = true
                                                    searchMessage = if (results.isEmpty()) "搜索未完成" else ""
                                                }
                                            }
                                        }
                                        override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: android.webkit.WebResourceResponse?) {
                                            val failingUrl = request?.url?.toString().orEmpty()
                                            if (failingUrl.isNotBlank() && failingUrl != searchPageUrl && failingUrl != view?.url.orEmpty()) return
                                            val status = response?.statusCode ?: 0
                                            if (request?.isForMainFrame == true && selectedTab == "搜索结果" &&
                                                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                                if (scheduleSearchRetry(view, failingUrl, status = status)) {
                                                    if (debug) java.io.File(filesDir, "search-web-error.json").writeText(
                                                        JSONObject().put("kind", "http-retry").put("url", failingUrl).put("status", status).toString()
                                                    )
                                                    return
                                                }
                                                if (debug) java.io.File(filesDir, "search-web-error.json").writeText(JSONObject().put("kind", "http").put("url", failingUrl).put("status", status).put("reason", response?.reasonPhrase.orEmpty()).toString())
                                                searchState = if (results.isEmpty()) "error" else "results"
                                                searchComplete = true
                                                searchMessage = if (results.isEmpty()) "搜索未完成" else ""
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
                                val routeProfile = activeSearchProfile
                                val target = if (routeProfile?.resolvePublishedRoute == true) {
                                    withContext(Dispatchers.IO) {
                                        PublishedSearchRouteResolver.resolve(requestedUrl, routeProfile)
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
                                        clearSearchWebViewProxy()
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
                            Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = MaterialTheme.colorScheme.surface) {
                                Column {
                                    Button(onClick = { showSearchBrowser = false }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("关闭网页并返回搜索结果") }
                                    Text("可在此完成网站验证；磁力链接仍由应用提取。", Modifier.padding(8.dp))
                                    AndroidView(factory = { context ->
                                        WebView(context).apply {
                                            settings.javaScriptEnabled = true
                                            settings.domStorageEnabled = true
                                            settings.javaScriptCanOpenWindowsAutomatically = false
                                            settings.setSupportMultipleWindows(false)
                                            settings.userAgentString = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                                            addJavascriptInterface(MagnetSearchBridge(onMagnet = { _, title, link, _, _ -> runOnUiThread {
                                                if (results.none { it.magnet == link }) results.add(MagnetResult(title, link))
                                                searchState = "results"
                                            } }), "FreeMagnetResults")
                                            webViewClient = object : WebViewClient() {
                                                override fun onPageFinished(view: WebView?, url: String?) {
                                                    scanForMagnets(view, activeQuery, activeSearchProfile, force = true)
                                                    if (searchNeedsFormSubmit && !isPublishedRoutePage(url)) view?.evaluateJavascript(searchInputPresenceScript()) { present ->
                                                        if (present == "true") { searchNeedsFormSubmit = false; injectSearch(view, activeQuery, activeSearchProfile) }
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

    private fun searchInputPresenceScript(profile: SearchProviderProfile? = activeSearchProfile): String {
        val selectors = profile?.queryInputSelectors?.takeIf { it.isNotEmpty() }
            ?: listOf("input[type=search]", "input[type=text]", "input:not([type])", "textarea")
        val quoted = JSONArray(selectors).toString()
        return """(function(){const selectors=$quoted;const blocked=/(?:user|email|pass|captcha|verify|code|phone|login)/i;return [...document.querySelectorAll(selectors.join(','))].some(e=>{const s=getComputedStyle(e);const hint=[e.name,e.id,e.placeholder,e.getAttribute('aria-label')||''].join(' ');return e.offsetWidth>0&&!e.disabled&&!e.readOnly&&!blocked.test(hint)&&s.visibility!=='hidden'&&s.display!=='none';});})()"""
    }

    private fun injectSearch(view: WebView?, query: String, profile: SearchProviderProfile?) {
        view?.url?.takeIf(String::isNotBlank)?.let { currentUrl ->
            searchNavigationPending = true
            pendingSearchUrl = currentUrl
        }
        val quoted = JSONObject.quote(query)
        val selectors = JSONArray(profile?.queryInputSelectors?.takeIf { it.isNotEmpty() }
            ?: listOf("input[type=search]", "input[type=text]", "input:not([type])", "textarea")).toString()
        val script = """(function() {
            const query = $quoted;
            const selectors = $selectors;
            let attempts = 0;
            const timer = setInterval(function() {
                if (++attempts > 50) { clearInterval(timer); return; }
                const blocked = /(?:user|email|pass|captcha|verify|code|phone|login)/i;
                const inputs = [...document.querySelectorAll(selectors.join(','))]
                    .filter(element => {
                        const style = getComputedStyle(element);
                        const hint = [element.name, element.id, element.placeholder,
                            element.getAttribute('aria-label') || ''].join(' ');
                        return element.offsetWidth > 0 && !element.disabled && !element.readOnly &&
                            style.visibility !== 'hidden' && style.display !== 'none' && !blocked.test(hint);
                    });
                const score = element => {
                    const hint = [element.name, element.id, element.placeholder,
                        element.getAttribute('aria-label') || ''].join(' ');
                    let value = element.matches('input[type=search]') ? 100 : 0;
                    if (/(?:^|[_-])(q|wd|kw|query|keyword|search|key|word)(?:$|[_-])/i.test(hint)) value += 80;
                    if (element.form && element.form.querySelector('button[type=submit],input[type=submit],button[lay-submit]')) value += 20;
                    if (element.matches('textarea')) value -= 10;
                    return value;
                };
                const input = inputs.sort((a, b) => score(b) - score(a))[0];
                if (!input) return;
                const form = input.form;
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
                const submittedUrl = location.href;
                setTimeout(function() {
                    if (location.href === submittedUrl && window.FreeMagnetResults &&
                        typeof window.FreeMagnetResults.onSearchSubmitted === 'function') {
                        window.FreeMagnetResults.onSearchSubmitted(location.href);
                    }
                }, 500);
            }, 250);
        })()"""
        view?.evaluateJavascript(script, null)
    }

    private fun isPendingPreSearchPage(pageUrl: String): Boolean =
        searchNavigationPending && pendingSearchUrl.isNotBlank() && pageUrl == pendingSearchUrl

    private fun scanForMagnets(view: WebView?, query: String, profile: SearchProviderProfile?, force: Boolean = false) {
        if (view == null) return
        val currentUrl = view.url.orEmpty()
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && currentUrl == lastScanUrl && now - lastScanAt < 800L) return
        lastScanUrl = currentUrl
        lastScanAt = now
        val quotedQuery = JSONObject.quote(query)
        val profileJson = profile?.toScannerJson()?.toString() ?: JSONObject().toString()
        val template = magnetScanScript ?: assets.open("magnet-search.js").bufferedReader(Charsets.UTF_8).use { it.readText() }.also { magnetScanScript = it }
        val script = template.replace("__QUERY_JSON__", quotedQuery)
            .replace("__PROFILE_JSON__", profileJson)
            .replace("__SESSION_JSON__", magnetSearchSession.toString())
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

    private suspend fun clearSearchWebViewProxy() {
        val supported = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        android.util.Log.i("MagnetSearchProxy", "direct route requested; overrideSupported=$supported")
        if (!supported) return
        withTimeoutOrNull(1_500L) {
            suspendCancellableCoroutine { continuation ->
                runCatching {
                    ProxyController.getInstance().setProxyOverride(
                        ProxyConfig.Builder().addDirect().build(),
                        java.util.concurrent.Executor { it.run() },
                        Runnable {
                            android.util.Log.i("MagnetSearchProxy", "direct route callback completed")
                            if (continuation.isActive) continuation.resume(Unit)
                        }
                    )
                }.onFailure {
                    android.util.Log.w("MagnetSearchProxy", "Could not clear stale WebView proxy", it)
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
        }
    }

    private fun isMagnet(value: String) = normalizeP2pResourceUri(value) != null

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

@Composable
private fun HomeFeatureCard(
    title: String,
    icon: ImageVector?,
    accent: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    symbol: String? = null,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Card(
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
        shape = shape,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.22f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp, pressedElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(if (compact) 12.dp else 16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 40.dp else 46.dp)
                    .background(accent.copy(alpha = 0.12f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (symbol != null) Text(symbol, fontSize = if (compact) 18.sp else 20.sp)
                else icon?.let { Icon(it, contentDescription = null, tint = accent, modifier = Modifier.size(if (compact) 22.dp else 24.dp)) }
            }
            Text(
                title,
                style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
