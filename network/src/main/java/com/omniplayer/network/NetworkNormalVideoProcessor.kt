package com.omniplayer.network

import com.omniplayer.network.model.NetworkRecord
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkSite
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.JavascriptInterface
import android.widget.FrameLayout
import java.util.concurrent.ConcurrentLinkedQueue
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal fun networkEpisodePlayerIntent(
    context: Context,
    site: NetworkSite,
    episode: NetworkEpisode,
    seriesTitle: String,
    episodes: List<NetworkEpisode>,
    poster: String,
    selectedParserSourceId: String = "",
    testHold: Boolean = false
): Intent = Intent(context, NetworkWebPlayerActivity::class.java)
    .putExtra(NetworkWebPlayerActivity.EXTRA_URL, episode.pageUrl)
    .putExtra(NetworkWebPlayerActivity.EXTRA_TITLE, NetworkEpisodeDisplay.title(seriesTitle, episode, preferSelectedSeries = site.id == "wsyzy"))
    .putExtra(NetworkWebPlayerActivity.EXTRA_SERIES_TITLE, seriesTitle)
    .putExtra(NetworkWebPlayerActivity.EXTRA_SITE, site.name)
    .putExtra(NetworkWebPlayerActivity.EXTRA_SITE_ID, site.id)
    .putExtra(NetworkWebPlayerActivity.EXTRA_REFERER, episode.pageUrl)
    .putExtra(NetworkWebPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, episode.pageUrl)
    .putExtra(NetworkWebPlayerActivity.EXTRA_SELECTED_PARSE_SOURCE_ID, selectedParserSourceId)
    .putExtra(NetworkWebPlayerActivity.EXTRA_POSTER, poster)
    .putExtra(NetworkWebPlayerActivity.EXTRA_EPISODES, NetworkEpisodeJson.encode(episodes))
    .putExtra(NetworkWebPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
    .putStringArrayListExtra(
        NetworkWebPlayerActivity.EXTRA_FALLBACK_URLS,
        ArrayList(NetworkParseSources.fallbackWebPages(context, episode.pageUrl, site.id))
    )
    .putExtra(NetworkWebPlayerActivity.EXTRA_TEST_HOLD, testHold)

class NetworkWebPlayerActivity : ComponentActivity() {
    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private var runtime: NetworkUserScriptRuntime? = null
    private var resolvedMediaUrl: String? = null
    private var validatedYoukuManifestUrl: String? = null
    private var extractionSessionId = 0L
    private var extractionFinished = false
    private var fallbackStarted = false
    private var fallbackPageReadyFor: String? = null
    private var failedParserPageUrl: String? = null
    private var pendingPlayerLaunched = false
    private var pendingPlayerCovered = false
    private var scriptResolutionFallbackActive = false
    private var scriptResolutionInFlight = false
    private var scriptResolutionAttempted = false
    private var siteScriptPageReady = false
    private var scriptSourceName = "default"
    private val playbackActivityMonitor = NetworkPlaybackActivityMonitor()
    private var framePlaybackReporter: androidx.webkit.ScriptHandler? = null
    private val requestedMediaCandidates = ConcurrentLinkedQueue<String>()
    @Volatile private var activePageUrl: String = ""
    private val scanHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val fallbackHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var parserPageUrls: List<String> = emptyList()
    private val fallbackPageUrls get() = parserPageUrls
    private val providerEpisodeUrl by lazy { intent.getStringExtra(EXTRA_PROVIDER_EPISODE_URL).orEmpty() }
    private var activeProviderEpisodeUrl: String = ""
    private val providerSite by lazy {
        val siteId = intent.getStringExtra(EXTRA_SITE_ID).orEmpty()
        NetworkSites.load(this).firstOrNull { it.id == siteId }
            ?: NetworkSites.defaults.firstOrNull { it.id == siteId }
    }
    private val activeProviderSite: NetworkSite?
        get() = NetworkCatalog.officialSiteForUrl(activePageUrl)
            ?: NetworkCatalog.officialSiteForUrl(activeProviderEpisodeUrl)
            ?: providerSite
    private val scriptFirstProvider: Boolean
        get() = NetworkNormalVideoProcessor.prefersSiteScriptFirst(activeProviderSite?.id.orEmpty())
    private val usesSiteScriptFirst get() = scriptFirstProvider && !scriptResolutionFallbackActive
    private val timeoutHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val scriptResolutionFallback = Runnable {
        if (isFinishing || resolvedMediaUrl != null || !scriptFirstProvider || scriptResolutionFallbackActive) return@Runnable
        lifecycleScope.launch {
            val clearManifest = findClearSelectedYoukuManifest()
            if (clearManifest != null) openNativePlayer(clearManifest)
            else resumeAfterSiteScript()
        }
    }

    private fun resumeAfterSiteScript() {
        if (isFinishing || resolvedMediaUrl != null || scriptResolutionFallbackActive) return
        scriptResolutionFallbackActive = true
        fallbackStarted = false
        requestedMediaCandidates.clear()
        Log.i(TAG, "site script produced no public media; resuming built-in discovery")
        // The periodic scanner stopped while the site script had priority.
        // Restart it before loading a parser page so that page and frame media
        // remain discoverable throughout the fallback rotation.
        scanHandler.removeCallbacks(scanRunnable)
        scanHandler.post(scanRunnable)
        if (fallbackPageUrls.isNotEmpty()) {
            startFallbackPages()
        } else {
            showDiagnostic("站点脚本未返回媒体，正在完成公开地址检查")
            fallbackHandler.removeCallbacks(emptyResolutionDeadline)
            fallbackHandler.postDelayed(emptyResolutionDeadline, NO_FALLBACK_SETTLE_MS)
        }
    }

    private val emptyResolutionDeadline = Runnable {
        if (isFinishing || resolvedMediaUrl != null || extractionFinished) return@Runnable
        val captured = requestedMediaCandidates.firstOrNull(NetworkMediaCandidates::isPublicMedia)
        if (captured != null) openNativePlayer(captured)
        else finishWithoutVideo("站点脚本与公开页面均未取得可播放媒体地址。可重试解析或切换线路。")
    }

    private suspend fun findClearSelectedYoukuManifest(): String? {
        if (activeProviderSite?.id != "youku") return null
        val manifest = requestedMediaCandidates.firstOrNull { candidate ->
            NetworkNormalVideoProcessor.isYoukuManifestForEpisode(candidate, activeProviderEpisodeUrl)
        } ?: return null
        val userAgent = webView.settings.userAgentString
        val cookie = CookieManager.getInstance().getCookie(manifest).orEmpty()
        val clear = withContext(Dispatchers.IO) {
            runCatching {
                val request = NetworkHttp.connect(manifest).userAgent(userAgent)
                    .header("Referer", activeProviderEpisodeUrl).ignoreContentType(true)
                    .maxBodySize(512_000).timeout(20_000)
                if (cookie.isNotBlank()) request.header("Cookie", cookie)
                NetworkNormalVideoProcessor.isClearHlsManifest(request.execute().body())
            }.getOrDefault(false)
        }
        return manifest.takeIf { clear }?.also { validatedYoukuManifestUrl = it }
    }
    private val resolutionTimeout = Runnable {
        if (!isFinishing && resolvedMediaUrl == null && !extractionFinished) {
            finishWithoutVideo("解析等待超时，尚未找到公开媒体地址；可重试或返回剧集列表")
        }
    }
    private val scanRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || resolvedMediaUrl != null || extractionFinished || !::webView.isInitialized) return
            // The WebView only extracts media. Keep page media silent behind the native player.
            webView.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
            webView.evaluateJavascript(FRAME_MEDIA_SCAN_SCRIPT, null)
            if (activePageUrl in fallbackPageUrls) {
                webView.evaluateJavascript(PARSER_CHALLENGE_SCAN_SCRIPT, null)
            }
            webView.evaluateJavascript(SILENCE_MEDIA_SCRIPT, null)
            scanHandler.postDelayed(this, 700L)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extractionSessionId = NetworkParserUiState.beginExtraction()
        lifecycleScope.launch {
            var handledRequest = NetworkParserUiState.retryRequests.value
            NetworkParserUiState.retryRequests.collect { request ->
                if (request != handledRequest) {
                    handledRequest = request
                    retryPlaybackRoute()
                }
            }
        }
        val fallbackEntryUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val officialEntryUrl = providerEpisodeUrl.ifBlank { fallbackEntryUrl }
        activeProviderEpisodeUrl = officialEntryUrl
        parserPageUrls = intent.getStringArrayListExtra(EXTRA_FALLBACK_URLS).orEmpty().ifEmpty {
            NetworkParseSources.fallbackWebPages(this, officialEntryUrl, providerSite?.id.orEmpty())
        }
        val cloudPlayerEntry = isCloudPlayerPage(fallbackEntryUrl)
        val selectedParserId = NetworkParseSources.explicitlySelectedId(this).orEmpty()
        val resumeFallback = intent.getBooleanExtra(EXTRA_START_FALLBACK, false)
        val selectedParserUrl = if (resumeFallback) fallbackPageUrls.firstOrNull() else
            NetworkParseSources.pageUrl(this, selectedParserId, officialEntryUrl)
                .takeUnless { scriptFirstProvider && selectedParserId.isBlank() }
        val initialUrl = fallbackEntryUrl.takeIf { cloudPlayerEntry } ?: selectedParserUrl ?: officialEntryUrl.takeIf { candidate ->
            candidate.startsWith("http://", true) || candidate.startsWith("https://", true)
        } ?: fallbackEntryUrl
        if (!initialUrl.startsWith("http://", true) && !initialUrl.startsWith("https://", true)) {
            finish()
            return
        }
        activePageUrl = initialUrl
        fallbackPageReadyFor = null
        fallbackStarted = selectedParserUrl != null
        scriptResolutionFallbackActive = cloudPlayerEntry || resumeFallback || (scriptFirstProvider && selectedParserUrl != null)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val scriptSource = NetworkScriptConfig.load(this)
        scriptSourceName = scriptSource.displayValue.ifBlank { "default" }
        val userAgent = if (scriptSource.desktopUserAgent) DESKTOP_USER_AGENT else MOBILE_USER_AGENT
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        webView = WebView(this).apply {
            // Render the selected provider page offscreen and expose only the
            // native player after a public media URL has been discovered.
            alpha = 0f
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.userAgentString = userAgent
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(MediaCandidateBridge(), "OmniMediaResolver")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                    val target = request?.url?.toString().orEmpty()
                    if (NetworkMediaCandidates.isPublicMedia(target) && requestedMediaCandidates.size < MAX_CAPTURED_MEDIA_CANDIDATES) {
                        requestedMediaCandidates.add(target)
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url?.toString() ?: return true
                    if (request.isForMainFrame && activePageUrl !in fallbackPageUrls && isOfficialProviderPage(target)) {
                        acceptProviderNavigation(target)
                    }
                    if (!usesSiteScriptFirst && NetworkMediaCandidates.isPublicMedia(target)) {
                        openNativePlayer(target)
                        return true
                    }
                    return !(target.startsWith("http://", true) || target.startsWith("https://", true))
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    url?.takeIf { activePageUrl !in fallbackPageUrls && isOfficialProviderPage(it) }
                        ?.let(::acceptProviderNavigation)
                    val currentFallback = activePageUrl.takeIf { it in fallbackPageUrls } ?: return
                    val currentNavigation = NetworkNormalVideoProcessor.isCurrentParserPageReady(
                        activeParserUrl = currentFallback,
                        callbackUrl = url,
                        currentWebViewUrl = view?.url,
                        failedParserUrl = failedParserPageUrl
                    )
                    if (currentNavigation) {
                        // Parser redirects can take longer than one HTTP request. Restart
                        // the load deadline for each current main-frame navigation.
                        scheduleNextFallbackPage(currentFallback, PARSER_PAGE_LOAD_TIMEOUT_MS)
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: android.webkit.WebResourceResponse?
                ) {
                    super.onReceivedHttpError(view, request, errorResponse)
                    val target = request?.url?.toString().orEmpty()
                    val statusCode = errorResponse?.statusCode ?: return
                    if (resolvedMediaUrl == null && request?.isForMainFrame == true && isOfficialProviderPage(target)) {
                        showDiagnostic("站点页面请求返回 HTTP $statusCode，继续尝试其他解析线路")
                        startFallbackPages()
                    } else if (resolvedMediaUrl == null && request?.isForMainFrame == true &&
                        target == activePageUrl && target in fallbackPageUrls &&
                        NetworkNormalVideoProcessor.shouldAdvancePastParserHttpFailure(statusCode)
                    ) {
                        failedParserPageUrl = target
                        Log.i(TAG, "parser-page-http-failure host=${hostOf(target)} status=$statusCode; advancing")
                        scheduleNextFallbackPage(target, 0L)
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: android.webkit.WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (resolvedMediaUrl == null && request?.isForMainFrame == true && !isFinishing) {
                        val code = error?.errorCode ?: 0
                        val failedUrl = request.url.toString()
                        val message = "视频网站页面加载失败（$code），无法获取公开播放地址"
                        showDiagnostic(message)
                        if (isOfficialProviderPage(failedUrl)) {
                            startFallbackPages()
                        } else if (failedUrl in fallbackPageUrls) {
                            scheduleNextFallbackPage(failedUrl, FAILED_PARSER_RETRY_MS)
                        }
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url in fallbackPageUrls && url != activePageUrl) return
                    if (activePageUrl !in fallbackPageUrls) {
                        url?.takeIf { isOfficialProviderPage(it) || it in fallbackPageUrls }?.let {
                            if (isOfficialProviderPage(it)) acceptProviderNavigation(it) else activePageUrl = it
                        }
                    }
                    val currentFallback = activePageUrl.takeIf { it in fallbackPageUrls }
                    val currentPageReady = currentFallback != null &&
                        NetworkNormalVideoProcessor.isCurrentParserPageReady(
                            activeParserUrl = currentFallback,
                            callbackUrl = url,
                            currentWebViewUrl = view?.url,
                            failedParserUrl = failedParserPageUrl
                        )
                    if (currentFallback != null) {
                        Log.i(
                            TAG,
                            "parser-page-finished route=${hostOf(currentFallback)} callback=${hostOf(url.orEmpty())} " +
                                "webview=${hostOf(view?.url.orEmpty())} ready=$currentPageReady"
                        )
                    }
                    if (currentFallback != null && currentPageReady && fallbackPageReadyFor != currentFallback) {
                        fallbackPageReadyFor = currentFallback
                        // Loading has its own deadline. Give the loaded page a full
                        // probe window for its video element and media requests.
                        scheduleNextFallbackPage(currentFallback, PARSER_PAGE_PROBE_WINDOW_MS)
                    }
                    Log.i(TAG, "provider-page-ready host=${hostOf(activePageUrl)}")
                    runtime?.injectCurrentPage()
                    if (usesSiteScriptFirst) {
                        if (!siteScriptPageReady && isOfficialProviderPage(activePageUrl)) {
                            siteScriptPageReady = true
                            // Give a loaded provider page its own window to request media.
                            fallbackHandler.removeCallbacks(scriptResolutionFallback)
                            fallbackHandler.postDelayed(scriptResolutionFallback, SCRIPT_RESOLUTION_TIMEOUT_MS)
                        }
                        view?.evaluateJavascript(START_SELECTED_EPISODE_SCRIPT, null)
                    }
                    view?.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
                    view?.evaluateJavascript(FRAME_MEDIA_SCAN_SCRIPT, null)
                    if (currentPageReady) view?.evaluateJavascript(PARSER_CHALLENGE_SCAN_SCRIPT, null)
                    if (currentPageReady) {
                        view?.evaluateJavascript(START_SELECTED_EPISODE_SCRIPT, null)
                    }
                }

            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                    consoleMessage ?: return false
                    runtime?.reportConsole(
                        consoleMessage.message().orEmpty(),
                        consoleMessage.lineNumber(),
                        consoleMessage.sourceId().orEmpty(),
                        consoleMessage.messageLevel().ordinal
                    )
                    return true
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    callback?.onCustomViewHidden()
                    webView.evaluateJavascript(SILENCE_MEDIA_SCRIPT, null)
                    webView.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
                    webView.evaluateJavascript(FRAME_MEDIA_SCAN_SCRIPT, null)
                }
            }
        }
        installFramePlaybackReporter(webView)
        root.addView(
            webView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        runtime = NetworkUserScriptRuntime(
            context = this,
            webView = webView,
            scope = lifecycleScope,
            onStatus = ::showDiagnostic,
            onMedia = ::openScriptMedia,
            onOpenTab = ::openScriptParserPage
        ).also { it.install() }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (webView.canGoBack()) webView.goBack() else finish() }
        })
        showDiagnostic("正在连接视频网站并检查公开播放地址")
        timeoutHandler.postDelayed(resolutionTimeout, resolutionDeadlineMs())
        webView.loadUrl(initialUrl)
        if (initialUrl in fallbackPageUrls) scheduleNextFallbackPage(initialUrl)
        scanHandler.post(scanRunnable)
        launchPendingNativePlayer()
        startBackgroundMediaResolution()
        lifecycleScope.launch {
            if (scriptFirstProvider && !scriptResolutionFallbackActive) {
                startScriptResolution()
            } else if (!scriptResolutionFallbackActive) {
                kotlinx.coroutines.delay(PUBLIC_MEDIA_PROBE_WINDOW_MS)
                continueResolutionAfterProbe()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (pendingPlayerLaunched) pendingPlayerCovered = true
    }

    override fun onResume() {
        super.onResume()
        if (pendingPlayerCovered && !isFinishing) {
            NetworkParserUiState.clear()
            finish()
        }
    }

    private fun launchPendingNativePlayer() {
        if (pendingPlayerLaunched || isFinishing) return
        pendingPlayerLaunched = true
        NetworkParserUiState.updateMessage("正在提取公开播放地址")
        startActivity(
            android.content.Intent(this, NetworkPlayerActivity::class.java)
                .putExtra(NetworkPlayerActivity.EXTRA_URL, "")
                .putExtra(NetworkPlayerActivity.EXTRA_TITLE, intent.getStringExtra(EXTRA_TITLE).orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_SERIES_TITLE, intent.getStringExtra(EXTRA_SERIES_TITLE).orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_SITE, intent.getStringExtra(EXTRA_SITE).orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, intent.getStringExtra(EXTRA_SITE_ID).orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_POSTER, intent.getStringExtra(EXTRA_POSTER).orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_REFERER, activeProviderEpisodeUrl)
                .putExtra(NetworkPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, activeProviderEpisodeUrl)
                .putExtra(NetworkPlayerActivity.EXTRA_EPISODES, intent.getStringExtra(EXTRA_EPISODES).orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID, intent.getStringExtra(EXTRA_CURRENT_EPISODE_ID).orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_PARSER_PENDING, true)
                .putExtra(NetworkPlayerActivity.EXTRA_PARSER_SESSION_ID, extractionSessionId)
        )
    }

    /** Keep public API and cloud probes off the click path; race them against page extraction. */
    private fun startBackgroundMediaResolution() {
        val site = activeProviderSite ?: return
        val episode = selectedEpisodeForResolution() ?: return
        val seriesTitle = intent.getStringExtra(EXTRA_SERIES_TITLE).orEmpty()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                NetworkMediaResolver.resolve(this@NetworkWebPlayerActivity, site, episode, seriesTitle)
            }
            when (result) {
                is ResolvedMedia.Direct -> openNativePlayer(result)
                is ResolvedMedia.Empty -> {
                    showDiagnostic(result.reason)
                    if (fallbackPageUrls.isNotEmpty()) startFallbackPages()
                    else lifecycleScope.launch { continueResolutionAfterProbe() }
                }
                is ResolvedMedia.NeedsScript -> {
                    if (isCloudPlayerPage(result.pageUrl)) openCloudPlayerPage(result.pageUrl)
                }
            }
        }
    }

    private fun openCloudPlayerPage(address: String) {
        if (isFinishing || resolvedMediaUrl != null || !isCloudPlayerPage(address)) return
        if (activePageUrl == address) return
        scriptResolutionFallbackActive = true
        fallbackHandler.removeCallbacksAndMessages(null)
        requestedMediaCandidates.clear()
        playbackActivityMonitor.reset()
        activePageUrl = address
        fallbackPageReadyFor = null
        showDiagnostic("正在使用云解析播放器提取当前剧集媒体")
        webView.loadUrl(address)
    }

    private fun isCloudPlayerPage(address: String): Boolean = runCatching {
        val uri = java.net.URI(address)
        uri.scheme in setOf("http", "https") && uri.host.equals("wsyzy.vip", true) && uri.path.startsWith("/m3u8/")
    }.getOrDefault(false)

    private fun selectedEpisodeForResolution(): NetworkEpisode? {
        val episodeUrl = activeProviderEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        if (episodeUrl.isBlank()) return null
        val episodeId = intent.getStringExtra(EXTRA_CURRENT_EPISODE_ID).orEmpty()
        return NetworkEpisodeJson.decode(intent.getStringExtra(EXTRA_EPISODES))
            .firstOrNull { it.id == episodeId }
            ?: NetworkEpisode(
                id = episodeId.ifBlank { episodeUrl },
                title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                pageUrl = episodeUrl
            )
    }

    private fun startFallbackPages() {
        if (activeProviderSite?.id == "wsyzy") return
        if (fallbackStarted || isFinishing || resolvedMediaUrl != null) return
        if (scriptFirstProvider && !scriptResolutionFallbackActive) {
            if (!scriptResolutionAttempted) {
                lifecycleScope.launch { startScriptResolution() }
                return
            }
            if (scriptResolutionInFlight) return
            scriptResolutionFallbackActive = true
        }
        val firstUrl = fallbackPageUrls.firstOrNull() ?: return
        fallbackStarted = true
        fallbackHandler.removeCallbacksAndMessages(null)
        requestedMediaCandidates.clear()
        activePageUrl = firstUrl
        fallbackPageReadyFor = null
        showDiagnostic("官方页面未发现可公开播放的媒体，正在尝试「${routeLabelFor(firstUrl, 0)}」")
        val providerReferer = activeProviderEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        playbackActivityMonitor.reset()
        webView.loadUrl(firstUrl, mapOf("Referer" to providerReferer))
        scheduleNextFallbackPage(firstUrl, PARSER_PAGE_LOAD_TIMEOUT_MS)
    }

    private fun scheduleNextFallbackPage(currentUrl: String, delayMs: Long = PARSER_PAGE_LOAD_TIMEOUT_MS) {
        if (currentUrl != activePageUrl) return
        fallbackHandler.removeCallbacksAndMessages(null)
        val currentIndex = fallbackPageUrls.indexOf(currentUrl)
        if (currentIndex < 0) return
        if (currentIndex >= fallbackPageUrls.lastIndex) {
            fallbackHandler.postDelayed({
                if (isFinishing || resolvedMediaUrl != null || activePageUrl != currentUrl) return@postDelayed
                if (holdRouteForPlayback(currentUrl)) return@postDelayed
                if (resumeWsyzyPlayback()) return@postDelayed
                val routeLabel = routeLabelFor(currentUrl, currentIndex)
                val message = "$routeLabel 未发现可公开播放的媒体，可重试或返回选择其他线路"
                finishWithoutVideo(message)
            }, delayMs)
            return
        }
        fallbackHandler.postDelayed({
            if (isFinishing || resolvedMediaUrl != null || activePageUrl != currentUrl) return@postDelayed
            if (holdRouteForPlayback(currentUrl)) return@postDelayed
            val nextUrl = fallbackPageUrls.getOrNull(currentIndex + 1) ?: return@postDelayed
            requestedMediaCandidates.clear()
            activePageUrl = nextUrl
            fallbackPageReadyFor = null
            val currentLabel = routeLabelFor(currentUrl, currentIndex)
            val nextLabel = routeLabelFor(nextUrl, currentIndex + 1)
            showDiagnostic("当前解析源「$currentLabel」未提取到媒体，正在尝试「$nextLabel」")
            playbackActivityMonitor.reset()
            webView.loadUrl(nextUrl, mapOf("Referer" to intent.getStringExtra(EXTRA_REFERER).orEmpty()))
            scheduleNextFallbackPage(nextUrl, PARSER_PAGE_LOAD_TIMEOUT_MS)
        }, delayMs)
    }

    /** Keep the site's own media route as the final fallback after its selected parser list. */
    private fun resumeWsyzyPlayback(): Boolean {
        if (activeProviderSite?.id != "wsyzy" || NetworkParseSources.explicitlySelectedId(this).isNullOrBlank()) return false
        val episodeUrl = activeProviderEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        if (NetworkCloudLibrary.isDirectMedia(episodeUrl)) {
            openNativePlayer(
                ResolvedMedia.Direct(
                    url = episodeUrl,
                    headers = NetworkCloudLibrary.mediaHeaders(),
                    sourceId = "wsyzy",
                    sourceName = "全网视频",
                    attemptNumber = fallbackPageUrls.size + 1,
                    mimeType = networkMediaMimeType(episodeUrl).orEmpty()
                )
            )
        } else {
            openCloudPlayerPage(NetworkCloudLibrary.playerPage(episodeUrl))
        }
        return true
    }

    /** 当前解析页的“线路N · 解析源名称”，无法匹配时退回线路序号。 */
    private fun routeLabelFor(pageUrl: String, index: Int): String {
        NetworkParseSources.labelForPage(this, activeProviderEpisodeUrl, pageUrl, activeProviderSite?.id.orEmpty())
            .takeIf(String::isNotBlank)?.let { return it }
        val host = runCatching { URI(pageUrl).host.orEmpty().removePrefix("www.") }.getOrDefault("")
        return NetworkParseSources.lineLabel(index, host.ifBlank { "未知解析源" })
    }

    private fun holdRouteForPlayback(currentUrl: String): Boolean {
        if (!isPlaybackActive()) return false
        val currentIndex = fallbackPageUrls.indexOf(currentUrl)
        val message = "「${routeLabelFor(currentUrl, currentIndex.coerceAtLeast(0))}」仍在播放声音，暂不切换解析源"
        showDiagnostic(message)
        scheduleNextFallbackPage(currentUrl, PLAYBACK_RECHECK_MS)
        return true
    }

    private fun isPlaybackActive(): Boolean {
        return playbackActivityMonitor.shouldHoldRoute(
            now = android.os.SystemClock.elapsedRealtime()
        )
    }

    /**
     * 页面（主文档或内嵌 iframe）开始输出声音时，保住当前解析线路并继续
     * 尝试提取公开媒体地址；此时切换线路会直接打断正在播放的内容。
     */
    private fun onPlaybackStateReported(isPlaying: Boolean, mainFrame: Boolean, frameId: String = "") {
        if (resolvedMediaUrl != null || isFinishing || usesSiteScriptFirst) return
        val now = android.os.SystemClock.elapsedRealtime()
        val changed = if (mainFrame) playbackActivityMonitor.updatePagePlayback(isPlaying, now)
        else playbackActivityMonitor.updateFramePlayback(frameId, isPlaying, now)
        if (!changed || !isPlaying) return
        val pageIndex = fallbackPageUrls.indexOf(activePageUrl)
        val label = if (pageIndex >= 0) routeLabelFor(activePageUrl, pageIndex) else "官方页面"
        showDiagnostic("「$label」正在播放声音，继续尝试提取公开媒体地址")
        if (pageIndex >= 0) scheduleNextFallbackPage(activePageUrl, PLAYBACK_RECHECK_MS)
    }

    /**
     * 解析页经常把真正的播放器放在跨域 iframe 里，主文档脚本既看不到也静音
     * 不了它。向每个 frame 注入开始即生效的上报脚本，只有真正出声（未静音、
     * 音量大于 0）的元素才算播放，避免页面自动静音播放的广告长期占住线路。
     */
    private fun installFramePlaybackReporter(target: WebView) {
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(
                androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT
            )) return
        framePlaybackReporter = runCatching {
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                target,
                FRAME_MEDIA_SCAN_SCRIPT + FRAME_PLAYBACK_REPORT_SCRIPT,
                setOf("*")
            )
        }.getOrNull()
    }

    private fun reportRenderedWebFrame() {
        if (isFinishing || resolvedMediaUrl != null) return
        showDiagnostic("检测到网页视频画面，继续提取内置播放器地址")
    }

    private fun showDiagnostic(message: String) {
        NetworkParserUiState.updateMessage(message)
    }

    private suspend fun continueResolutionAfterProbe() {
        if (isFinishing || resolvedMediaUrl != null) return
        if (activeProviderSite?.id == "wsyzy") {
            showDiagnostic("正在从全网视频站点提取所选剧集")
            return
        }
        if (scriptFirstProvider && !scriptResolutionFallbackActive) {
            startScriptResolution()
            return
        }
        if (fallbackPageUrls.isNotEmpty()) {
            startFallbackPages()
            return
        }
        showDiagnostic("尚未发现媒体地址，正在启用辅助解析")
        val code = NetworkScriptLoader.load(this)
        if (code != null) {
            runtime?.start(code, scriptSourceName)
            webView.evaluateJavascript(START_SELECTED_EPISODE_SCRIPT, null)
            webView.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
        } else {
            showDiagnostic("辅助解析脚本暂不可用，仍在探测公开媒体；可重试或返回剧集页")
        }
    }

    private suspend fun startScriptResolution() {
        if (isFinishing || resolvedMediaUrl != null || scriptResolutionInFlight) return
        scriptResolutionInFlight = true
        scriptResolutionAttempted = true
        fallbackHandler.removeCallbacksAndMessages(null)
        // Bound the whole attempt, including a slow userscript download.
        // Otherwise the seven parser pages may never be reached before timeout.
        fallbackHandler.postDelayed(scriptResolutionFallback, SCRIPT_RESOLUTION_TIMEOUT_MS + PROVIDER_PAGE_LOAD_GRACE_MS)
        try {
            showDiagnostic("正在使用站点脚本解析")
            val code = try {
                NetworkScriptLoader.load(this)
            } catch (error: Exception) {
                Log.w(TAG, "userscript load failed", error)
                null
            }
            if (scriptResolutionFallbackActive || isFinishing || resolvedMediaUrl != null) return
            if (code == null) {
                fallbackHandler.removeCallbacks(scriptResolutionFallback)
                scriptResolutionFallbackActive = true
                scanHandler.removeCallbacks(scanRunnable)
                scanHandler.post(scanRunnable)
                if (fallbackPageUrls.isNotEmpty()) {
                    showDiagnostic("站点脚本暂不可用，正在尝试已启用的辅助解析线路")
                    startFallbackPages()
                } else {
                    showDiagnostic("站点脚本暂不可用且没有启用辅助解析线路，请检查网络或解析设置")
                    fallbackHandler.removeCallbacks(emptyResolutionDeadline)
                    fallbackHandler.postDelayed(emptyResolutionDeadline, NO_FALLBACK_SETTLE_MS)
                }
                return
            }
            runtime?.start(code, scriptSourceName)
            webView.evaluateJavascript(START_SELECTED_EPISODE_SCRIPT, null)
        } finally {
            scriptResolutionInFlight = false
        }
    }

    private fun retryPlaybackRoute() {
        if (isFinishing) return
        validatedYoukuManifestUrl = null
        siteScriptPageReady = false
        extractionFinished = false
        playbackActivityMonitor.reset()
        NetworkParserUiState.retryExtraction(extractionSessionId)
        scanHandler.post(scanRunnable)
        timeoutHandler.removeCallbacks(resolutionTimeout)
        timeoutHandler.postDelayed(resolutionTimeout, resolutionDeadlineMs())
        fallbackHandler.removeCallbacksAndMessages(null)
        requestedMediaCandidates.clear()
        val episodeUrl = activeProviderEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        if (activeProviderSite?.id == "wsyzy") {
            val target = if (NetworkCloudLibrary.isDirectMedia(episodeUrl)) episodeUrl else NetworkCloudLibrary.playerPage(episodeUrl)
            resolvedMediaUrl = null
            scriptResolutionFallbackActive = true
            fallbackStarted = true
            activePageUrl = target
            fallbackPageReadyFor = null
            showDiagnostic("正在重试全网视频剧集")
            webView.loadUrl(target)
            return
        }
        val selectedId = NetworkParseSources.explicitlySelectedId(this).orEmpty()
        failedParserPageUrl = null
        val selectedPage = NetworkParseSources.pageUrl(this, selectedId, episodeUrl)
        if (scriptFirstProvider && selectedPage == null) {
            resolvedMediaUrl = null
            scriptResolutionFallbackActive = false
            fallbackStarted = false
            scriptResolutionAttempted = false
            activePageUrl = episodeUrl
            fallbackPageReadyFor = null
            webView.loadUrl(episodeUrl)
            lifecycleScope.launch { startScriptResolution() }
            return
        }
        val target = selectedPage ?: episodeUrl
        if (target.isBlank()) return
        scriptResolutionFallbackActive = scriptFirstProvider && selectedPage != null
        fallbackStarted = selectedPage != null
        resolvedMediaUrl = null
        activePageUrl = target
        fallbackPageReadyFor = null
        showDiagnostic("正在重试所选剧集并检查公开播放地址")
        webView.loadUrl(target, if (selectedPage != null) mapOf("Referer" to episodeUrl) else emptyMap())
        if (target in fallbackPageUrls) scheduleNextFallbackPage(target)
        webView.evaluateJavascript(START_SELECTED_EPISODE_SCRIPT, null)
        webView.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
        lifecycleScope.launch {
            kotlinx.coroutines.delay(PUBLIC_MEDIA_PROBE_WINDOW_MS)
            continueResolutionAfterProbe()
        }
    }

    private fun finishWithoutVideo(reason: String) {
        if (extractionFinished || resolvedMediaUrl != null || isFinishing) {
            Log.w(TAG, "empty-result-skipped session=$extractionSessionId finished=$extractionFinished resolved=${resolvedMediaUrl != null} finishing=$isFinishing")
            return
        }
        extractionFinished = true
        scanHandler.removeCallbacksAndMessages(null)
        fallbackHandler.removeCallbacksAndMessages(null)
        timeoutHandler.removeCallbacksAndMessages(null)
        if (::webView.isInitialized) {
            webView.evaluateJavascript("document.querySelectorAll('video,audio').forEach(media => { media.pause(); media.muted = true; })", null)
            webView.stopLoading()
        }
        showDiagnostic(reason)
        NetworkParserUiState.complete(ScriptExtractionResult.Empty(extractionSessionId, reason))
        Log.i(TAG, "empty-result-published session=$extractionSessionId")
    }

    private fun isOfficialProviderPage(pageUrl: String): Boolean {
        return NetworkCatalog.officialSiteForUrl(pageUrl) != null
    }

    private fun acceptProviderNavigation(pageUrl: String) {
        val destination = NetworkCatalog.officialSiteForUrl(pageUrl) ?: return
        val previous = NetworkCatalog.officialSiteForUrl(activeProviderEpisodeUrl) ?: providerSite
        if (previous?.id != destination.id) {
            Log.i(TAG, "provider-handoff from=${previous?.id.orEmpty()} to=${destination.id}")
            activeProviderEpisodeUrl = pageUrl
            parserPageUrls = NetworkParseSources.fallbackWebPages(this, pageUrl, destination.id)
            fallbackStarted = false
            fallbackPageReadyFor = null
            failedParserPageUrl = null
            siteScriptPageReady = false
        }
        activePageUrl = pageUrl
    }

    private inner class MediaCandidateBridge {
        @JavascriptInterface
        fun onAccessRestricted(reason: String) {
            runOnUiThread {
                if (isFinishing || resolvedMediaUrl != null) return@runOnUiThread
                val message = reason.trim().ifBlank { "当前解析页没有提取到媒体。请重试或返回剧集列表。" }
                finishWithoutVideo(message)
            }
        }

        @JavascriptInterface
        fun onPagePlaybackState(isPlaying: Boolean) {
            runOnUiThread { onPlaybackStateReported(isPlaying, mainFrame = true) }
        }

        /** 来自 iframe 的播放状态上报（解析页常把真正的播放器放在跨域内嵌页里）。 */
        @JavascriptInterface
        fun onFramePlaybackState(frameId: String, isPlaying: Boolean) {
            runOnUiThread { onPlaybackStateReported(isPlaying, mainFrame = false, frameId = frameId) }
        }

        @JavascriptInterface
        fun onRenderedWebFrame(isLongForm: Boolean) {
            runOnUiThread {
                if (isFinishing || resolvedMediaUrl != null || (usesSiteScriptFirst && !isLongForm)) return@runOnUiThread
                reportRenderedWebFrame()
            }
        }

        @JavascriptInterface
        fun onCandidates(json: String) {
            val payload = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            val resources = payload.optJSONArray("resources")
            val resourceUrls = buildList {
                resources?.let { rows -> for (index in 0 until rows.length()) add(rows.optString(index)) }
                addAll(requestedMediaCandidates)
            }
            if (!payload.optBoolean("selectedPageVideo")) {
                val captured = NetworkMediaCandidates.selectCapturedParserMedia(
                    isParserPage = activePageUrl in fallbackPageUrls,
                    playbackActive = isPlaybackActive(),
                    resourceUrls = resourceUrls
                ) ?: return
                Log.i(TAG, "parser-frame-media-captured route=${routeLabelFor(activePageUrl, fallbackPageUrls.indexOf(activePageUrl))} host=${hostOf(captured)}")
                runOnUiThread { openNativePlayer(captured) }
                return
            }
            val activeVideo = payload.optString("activeVideo").takeIf(String::isNotBlank) ?: return
            val urls = if (usesSiteScriptFirst) {
                // A resource request alone may be an advert or another episode.
                // A short pre-roll advert is not the selected episode. Only
                // promote a playing long-form element while the script has priority.
                if (!payload.optBoolean("selectedPagePlaying") || !payload.optBoolean("selectedPageLongForm")) return
                NetworkMediaCandidates.select(activeVideo, emptyList())
            } else NetworkMediaCandidates.select(
                activeVideo,
                resourceUrls
            )
            if (urls.isEmpty()) return
            Log.i(TAG, "media-scan candidates=${urls.size} active=${payload.optString("activeVideo").isNotBlank()}")
            runOnUiThread { openNativePlayer(urls.first()) }
        }

        @JavascriptInterface
        fun onParserChallenge(evidence: String) {
            runOnUiThread {
                val parserUrl = activePageUrl
                if (isFinishing || resolvedMediaUrl != null || parserUrl !in fallbackPageUrls ||
                    failedParserPageUrl == parserUrl ||
                    !NetworkNormalVideoProcessor.isParserChallengeEvidence(evidence)
                ) return@runOnUiThread
                failedParserPageUrl = parserUrl
                fallbackPageReadyFor = null
                Log.i(TAG, "parser-challenge-detected host=${hostOf(parserUrl)}; advancing")
                showDiagnostic("当前解析线路停在站点验证页，正在尝试下一条线路")
                scheduleNextFallbackPage(parserUrl, 0L)
            }
        }

    }

    private fun openNativePlayer(mediaUrl: String) = openNativePlayer(mediaUrl, emptyMap())

    private fun openNativePlayer(mediaUrl: String, mediaHeaders: Map<String, String>) {
        openNativePlayer(ResolvedMedia.Direct(mediaUrl, mediaHeaders))
    }

    private fun openScriptMedia(payload: String) {
        val descriptor = runCatching { org.json.JSONObject(payload) }.getOrNull()
        if (descriptor == null) {
            openNativePlayer(payload)
            return
        }
        val url = descriptor.optString("url")
        if (url.isBlank()) return
        val headers = descriptor.optJSONObject("headers")?.let { values ->
            buildMap {
                values.keys().forEach { key ->
                    values.optString(key).takeIf(String::isNotBlank)?.let { put(key, it) }
                }
            }
        }.orEmpty()
        val drmJson = descriptor.optJSONObject("drm")
        val drm = drmJson?.let { value ->
            val schemeUuid = value.optString("schemeUuid")
            if (schemeUuid.isBlank()) return@let null
            val licenseHeaders = value.optJSONObject("requestHeaders")?.let { values ->
                buildMap {
                    values.keys().forEach { key ->
                        values.optString(key).takeIf(String::isNotBlank)?.let { put(key, it) }
                    }
                }
            }.orEmpty()
            NetworkDrmConfiguration(
                schemeUuid = schemeUuid,
                licenseUri = value.optString("licenseUri"),
                requestHeaders = licenseHeaders
            )
        }
        openNativePlayer(ResolvedMedia.Direct(
            url = url,
            headers = headers,
            sourceId = descriptor.optString("sourceId"),
            sourceName = descriptor.optString("sourceName"),
            attemptNumber = descriptor.optInt("attemptNumber"),
            mimeType = descriptor.optString("mimeType"),
            drmConfiguration = drm
        ))
    }

    private fun openScriptParserPage(address: String) {
        if (isFinishing || resolvedMediaUrl != null) return
        val episodeUrl = activeProviderEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        val configuredPage = NetworkParseSources.enabled(this)
            .asSequence()
            .filter { it.kind == ParseKind.WEB_PAGE }
            .map { it.pageUrl(episodeUrl) }
            .firstOrNull { it == address && it in fallbackPageUrls }
        if (configuredPage == null) {
            showDiagnostic("脚本请求打开未配置的页面：${hostOf(address)}")
            return
        }
        scriptResolutionFallbackActive = true
        fallbackStarted = true
        fallbackHandler.removeCallbacksAndMessages(null)
        requestedMediaCandidates.clear()
        playbackActivityMonitor.reset()
        activePageUrl = configuredPage
        fallbackPageReadyFor = null
        showDiagnostic("脚本正在打开解析线路：${routeLabelFor(configuredPage, fallbackPageUrls.indexOf(configuredPage))}")
        webView.loadUrl(configuredPage, mapOf("Referer" to episodeUrl))
        scheduleNextFallbackPage(configuredPage)
    }

    private fun openNativePlayer(media: ResolvedMedia.Direct) {
        val mediaUrl = media.url
        val mediaHeaders = media.headers
        val validBilibiliDashPair = activeProviderSite?.id == "bilibili" &&
            NetworkSiteSearchAdapters.isBilibiliDashTrack(mediaUrl) &&
            NetworkSiteSearchAdapters.isBilibiliDashTrack(media.secondaryAudioUrl)
        if (resolvedMediaUrl != null || extractionFinished || isFinishing ||
            (!NetworkMediaCandidates.isPublicMedia(mediaUrl) && !validBilibiliDashPair)) return
        if (NetworkMediaCandidates.isYoukuManifest(mediaUrl) && validatedYoukuManifestUrl != mediaUrl) return
        resolvedMediaUrl = mediaUrl
        timeoutHandler.removeCallbacks(resolutionTimeout)
        fallbackHandler.removeCallbacks(scriptResolutionFallback)
        fallbackHandler.removeCallbacksAndMessages(null)
        logPlaybackRoute("native-player-start", mediaUrl)
        scanHandler.removeCallbacks(scanRunnable)
        showDiagnostic("已提取播放地址，正在打开内置播放器")
        val attemptedPage = fallbackPageUrls.indexOf(activePageUrl)
        val officialEpisodePageUrl = activeProviderEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        val referer = mediaHeaders["Referer"] ?: if (isCloudPlayerPage(activePageUrl)) activePageUrl else
            NetworkNormalVideoProcessor.mediaReferer(
                officialEpisodePageUrl,
                activePageUrl.ifBlank { webView.url.orEmpty() },
                attemptedPage >= 0,
                activeProviderSite?.id.orEmpty()
            )
        val remainingPages = if (attemptedPage < 0) fallbackPageUrls else fallbackPageUrls.drop(attemptedPage + 1)
        NetworkParserUiState.complete(ScriptExtractionResult.Video(
            sessionId = extractionSessionId,
            url = mediaUrl,
            referer = referer,
            cookie = mediaHeaders["Cookie"] ?: CookieManager.getInstance().getCookie(mediaUrl)
                ?: CookieManager.getInstance().getCookie(referer).orEmpty(),
            userAgent = mediaHeaders["User-Agent"] ?: webView.settings.userAgentString,
            remainingPages = remainingPages,
            fromFallbackPage = attemptedPage >= 0,
            sourceId = NetworkParseSources.sourceForPage(this, officialEpisodePageUrl, activePageUrl)?.id
                ?: if (isCloudPlayerPage(activePageUrl)) "cloud-wsyzy" else "official-${activeProviderSite?.id.orEmpty()}",
            sourceName = NetworkParseSources.sourceForPage(this, officialEpisodePageUrl, activePageUrl)?.name
                ?: if (isCloudPlayerPage(activePageUrl)) "无损云解析" else "${activeProviderSite?.name ?: intent.getStringExtra(EXTRA_SITE).orEmpty()}站点脚本",
            attemptNumber = if (isCloudPlayerPage(activePageUrl)) 1 else NetworkParseSources.attemptNumber(fallbackPageUrls, activePageUrl),
            mimeType = media.mimeType,
            drmConfiguration = media.drmConfiguration,
            secondaryAudioUrl = media.secondaryAudioUrl
        ))
        NetworkParserUiState.clear()
        finish()
    }

    private fun logPlaybackRoute(stage: String, mediaUrl: String) {
        // Signed media URLs often contain short-lived credentials. Log only the
        // host and path extension so acceptance logs cannot expose query tokens.
        Log.i(TAG, "$stage host=${hostOf(mediaUrl)} type=${mediaType(mediaUrl)}")
    }

    private fun hostOf(raw: String): String = runCatching { java.net.URI(raw).host.orEmpty() }.getOrDefault("")

    private fun mediaType(raw: String): String = runCatching {
        java.net.URI(raw).path.orEmpty().substringAfterLast('.', "unknown").lowercase()
    }.getOrDefault("unknown")

    override fun onDestroy() {
        runCatching { framePlaybackReporter?.remove() }
        framePlaybackReporter = null
        scanHandler.removeCallbacksAndMessages(null)
        fallbackHandler.removeCallbacks(scriptResolutionFallback)
        fallbackHandler.removeCallbacksAndMessages(null)
        timeoutHandler.removeCallbacksAndMessages(null)
        runtime?.release()
        if (isFinishing) NetworkParserUiState.clear()
        runCatching {
            root.removeView(webView)
            webView.stopLoading()
            webView.removeJavascriptInterface("OmniMediaResolver")
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "NetworkWebPlayer"
        private const val PUBLIC_MEDIA_PROBE_WINDOW_MS = 12_000L
        // Seven parser pages may each need loading and post-load probe time.
        private const val MAX_RESOLUTION_TIME_MS = 150_000L
        private const val NO_FALLBACK_SETTLE_MS = 8_000L
        private const val PARSER_PAGE_LOAD_TIMEOUT_MS = 3_500L
        private const val PARSER_PAGE_PROBE_WINDOW_MS = 3_500L
        private const val PLAYBACK_RECHECK_MS = 8_000L
        private const val SCRIPT_RESOLUTION_TIMEOUT_MS = 4_000L
        private const val PROVIDER_PAGE_LOAD_GRACE_MS = 1_000L
        private const val FAILED_PARSER_RETRY_MS = 1_000L
        private const val MAX_CAPTURED_MEDIA_CANDIDATES = 64
        const val EXTRA_URL = "network-web-url"
        const val EXTRA_TITLE = "network-web-title"
        const val EXTRA_SERIES_TITLE = "network-web-series-title"
        const val EXTRA_SELECTED_PARSE_SOURCE_ID = "network-web-selected-parse-source-id"
        const val EXTRA_REFERER = "network-web-referer"
        const val EXTRA_SITE = "network-web-site"
        const val EXTRA_SITE_ID = "network-web-site-id"
        const val EXTRA_POSTER = "network-web-poster"
        const val EXTRA_EPISODES = "network-web-episodes"
        const val EXTRA_CURRENT_EPISODE_ID = "network-web-current-episode-id"
        const val EXTRA_FALLBACK_URLS = "network-web-fallback-urls"
        const val EXTRA_PROVIDER_EPISODE_URL = "network-web-provider-episode-url"
        const val EXTRA_TEST_HOLD = "network-web-test-hold"
        const val EXTRA_START_FALLBACK = "network-web-start-fallback"

        private const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        private const val SILENCE_MEDIA_SCRIPT = """
            (function(){
              try {
                function silence(root){
                  var nodes=root.querySelectorAll('video,audio');
                  for(var i=0;i<nodes.length;i++){
                    var media=nodes[i];
                    if(!media.muted) media.muted=true;
                    if(media.volume!==0) media.volume=0;
                  }
                }
                silence(document);
                if(!window.__omniSilenceObserver){
                  window.__omniSilenceObserver=true;
                  new MutationObserver(function(){silence(document);}).observe(document,{childList:true,subtree:true});
                  var silenceEvent=function(event){
                    if(event.target instanceof HTMLMediaElement){event.target.muted=true;event.target.volume=0;}
                  };
                  document.addEventListener('play',silenceEvent,true);
                  document.addEventListener('volumechange',silenceEvent,true);
                  var prototype=window.HTMLMediaElement&&HTMLMediaElement.prototype;
                  if(prototype&&!prototype.__omniMutedPlay){
                    var originalPlay=prototype.play;
                    prototype.play=function(){this.muted=true;this.volume=0;return originalPlay.apply(this,arguments);};
                    prototype.__omniMutedPlay=true;
                  }
                }
              } catch(e) {}
            })();
        """

        private const val MEDIA_SCAN_SCRIPT = """
            (function(){
              try {
                var dialogs=document.querySelectorAll('[role="dialog"],[aria-modal="true"],.modal,.popup,.dialog,[class*="modal"],[class*="popup"],[class*="dialog"],[class*="download"],[id*="modal"],[id*="popup"],[id*="download"]');
                dialogs.forEach(function(dialog){
                  var dialogText=(dialog.innerText||dialog.textContent||'').toLowerCase();
                  var requiresLogin=/登录后观看|登录后继续|请先登录|需要登录|会员专享|vip only|sign in to watch|log in to watch|login required/i.test(dialogText);
                  if(requiresLogin){
                    return;
                  }
                  var controls=dialog.querySelectorAll('button,a,[role="button"],[aria-label],[title],[data-dismiss],[class*="close"],[id*="close"]');
                  for(var i=0;i<controls.length;i++){
                    var control=controls[i];
                    var style=window.getComputedStyle(control), rect=control.getBoundingClientRect();
                    if(style.display==='none'||style.visibility==='hidden'||rect.width===0||rect.height===0) continue;
                    var label=(control.getAttribute('aria-label')||control.getAttribute('title')||control.getAttribute('data-dismiss')||control.innerText||control.textContent||'').trim().toLowerCase();
                    var closeGlyph=/close|dismiss|popup-close|modal-close|dialog-close/i.test(control.className||'');
                    if(closeGlyph||/^(close|dismiss|关闭|取消|稍后|以后再说|暂不|不再提醒|跳过|稍后登录|以后登录|skip|later|maybe later|continue without login|not now|no thanks)$/.test(label)){
                      control.click();
                      break;
                    }
                  }
                });
                var activeVideo=null,activeArea=0,selectedPagePlaying=false,selectedPageLongForm=false;
                var pageIsPlaying=false;
                document.querySelectorAll('video').forEach(function(v){
                  var rect=v.getBoundingClientRect(),style=getComputedStyle(v);
                  var area=rect.width*rect.height;
                  if(!v.paused&&!v.ended&&!v.muted&&(v.volume||0)>0&&v.currentTime>0&&v.readyState>=2&&v.videoWidth>0&&v.videoHeight>0) pageIsPlaying=true;
                  if(area>0&&style.display!=='none'&&style.visibility!=='hidden'&&!v.paused&&v.videoWidth>0&&v.videoHeight>0&&!v.__omniFrameObservationPending&&!v.__omniFrameObserved){
                    v.__omniFrameObservationPending=true;
                    if(v.requestVideoFrameCallback) v.requestVideoFrameCallback(function(){
                      v.__omniFrameObservationPending=false;
                      v.__omniFrameObserved=true;
                      if(window.OmniMediaResolver) window.OmniMediaResolver.onRenderedWebFrame(v.duration>=120||v.duration===Infinity);
                    });
                    else if(v.currentTime>0&&window.OmniMediaResolver){v.__omniFrameObserved=true;window.OmniMediaResolver.onRenderedWebFrame(v.duration>=120||v.duration===Infinity);}
                  }
                  if(area>activeArea && style.display!=='none' && style.visibility!=='hidden'){
                    activeVideo=v.currentSrc || v.src || '';
                    activeArea=area;
                    selectedPagePlaying=!v.paused&&v.currentTime>0;
                    selectedPageLongForm=v.duration>=120||v.duration===Infinity;
                  }
                });
                if(window.OmniMediaResolver) window.OmniMediaResolver.onPagePlaybackState(pageIsPlaying);
                if(!activeVideo) return;
                var urls=[];
                performance.getEntriesByType('resource').forEach(function(r){
                  if(/\.(m3u8|mpd|mp4|m4v|webm|mov|mkv|avi|flv|ogv|3gp)(?:$|[?#])/i.test(r.name)) urls.push(r.name);
                });
                var seen=Object.create(null);
                urls=urls.filter(function(u){return u && !seen[u] && (seen[u]=1)});
                if(window.OmniMediaResolver) window.OmniMediaResolver.onCandidates(JSON.stringify({selectedPageVideo:!!activeVideo,selectedPagePlaying:selectedPagePlaying,selectedPageLongForm:selectedPageLongForm,activeVideo:activeVideo,resources:urls}));
              } catch(e) {}
            })();
        """

        /** Scan visible video elements in the selected page and same-origin frames. */
        private const val FRAME_MEDIA_SCAN_SCRIPT = """
            (function(){
              try {
                if(window.__omniFrameMediaScan) return;
                window.__omniFrameMediaScan=true;
                function scan(){ try {
                var docs=[document], seen=[];
                for(var i=0;i<docs.length&&i<12;i++){
                  var doc=docs[i];
                  if(seen.indexOf(doc)>=0) continue;
                  seen.push(doc);
                  var frames=doc.querySelectorAll('iframe,frame');
                  for(var f=0;f<frames.length&&docs.length<12;f++){
                    try { if(frames[f].contentDocument) docs.push(frames[f].contentDocument); } catch(e) {}
                  }
                }
                var active=null, bestScore=-1, selectedPagePlaying=false, selectedPageLongForm=false, urls=[];
                var pageIsPlaying=false;
                docs.forEach(function(doc){
                  var text=(doc.body&&(doc.body.innerText||doc.body.textContent)||'').toLowerCase();
                  doc.querySelectorAll('video').forEach(function(v){
                    var r=v.getBoundingClientRect(),s=doc.defaultView.getComputedStyle(v);
                    if(r.width<=0||r.height<=0||s.display==='none'||s.visibility==='hidden') return;
                    var playing=!v.paused&&v.currentTime>0;
                    if(playing&&!v.muted&&(v.volume||0)>0&&v.readyState>=2&&v.videoWidth>0&&v.videoHeight>0) pageIsPlaying=true;
                    if(playing&&v.videoWidth>0&&v.videoHeight>0&&!v.__omniFrameObservationPending&&!v.__omniFrameObserved){
                      v.__omniFrameObservationPending=true;
                      if(v.requestVideoFrameCallback) v.requestVideoFrameCallback(function(){
                        v.__omniFrameObservationPending=false;
                        v.__omniFrameObserved=true;
                        if(window.OmniMediaResolver) window.OmniMediaResolver.onRenderedWebFrame(v.duration>=120||v.duration===Infinity);
                      });
                      else if(window.OmniMediaResolver){v.__omniFrameObserved=true;window.OmniMediaResolver.onRenderedWebFrame(v.duration>=120||v.duration===Infinity);}
                    }
                    var score=(playing?1000000000:0)+(r.width*r.height);
                    if(score>bestScore){bestScore=score;active=v.currentSrc||v.src||'';selectedPagePlaying=playing;selectedPageLongForm=v.duration>=120||v.duration===Infinity;}
                  });
                  doc.defaultView.performance.getEntriesByType('resource').forEach(function(entry){
                    if(/\.(m3u8|mpd|mp4|m4v|webm|mov|mkv|avi|flv|ogv|3gp)(?:$|[?#])/i.test(entry.name)) urls.push(entry.name);
                  });
                });
                if(window.OmniMediaResolver) window.OmniMediaResolver.onPagePlaybackState(pageIsPlaying);
                if(active&&window.OmniMediaResolver){
                  window.OmniMediaResolver.onCandidates(JSON.stringify({selectedPageVideo:true,selectedPagePlaying:selectedPagePlaying,selectedPageLongForm:selectedPageLongForm,activeVideo:active,resources:urls}));
                }
                docs.forEach(function(doc){doc.querySelectorAll('video,audio').forEach(function(media){media.muted=true;media.volume=0;});});
                } catch(e) {} }
                scan();
                setInterval(scan,700);
              } catch(e) {}
            })();
        """

        /** Report recognizable verification interstitials without trying to solve them. */
        private const val PARSER_CHALLENGE_SCAN_SCRIPT = """
            (function(){
              try {
                if(window.__omniParserChallengeReported) return;
                var text=((document.title||'')+' '+(document.body&&document.body.innerText||'')).slice(0,12000);
                if(/just a moment|checking your browser|verify you are human|complete the security check|enable javascript and cookies to continue|cloudflare.{0,30}(challenge|verification)/i.test(text)){
                  window.__omniParserChallengeReported=true;
                  if(window.OmniMediaResolver) window.OmniMediaResolver.onParserChallenge(text.slice(0,1200));
                }
              } catch(e) {}
            })();
        """

        /**
         * Reports rendered video from every frame. Cross-origin player iframes
         * are invisible to the main-document scanner. Audio alone must not pin
         * a parser route when the embedded player has no video frame.
         */
        private const val FRAME_PLAYBACK_REPORT_SCRIPT = """
            (function(){
              try { if(window.__omniFramePlaybackReporter) return; window.__omniFramePlaybackReporter=true; } catch(e) { return; }
              var isSubFrame=false;
              try { isSubFrame = window.top !== window; } catch(e) { isSubFrame = true; }
              if(!isSubFrame) return;
              var frameId='frame-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2);
              function report(){
                var playing=false;
                try {
                  var nodes=document.querySelectorAll('video');
                  for(var i=0;i<nodes.length;i++){
                    var video=nodes[i];
                    if(!video.paused&&!video.ended&&video.readyState>=2&&video.videoWidth>0&&video.videoHeight>0){playing=true;break;}
                  }
                } catch(e) { playing=false; }
                try { if(window.OmniMediaResolver) window.OmniMediaResolver.onFramePlaybackState(frameId,playing); } catch(e) {}
              }
              report();
              setInterval(report,1000);
              window.addEventListener('pagehide',function(){
                try { if(window.OmniMediaResolver) window.OmniMediaResolver.onFramePlaybackState(frameId,false); } catch(e) {}
              });
            })();
        """

        /** Starts site-page playback when available; media extraction runs independently. */
        private const val START_SELECTED_EPISODE_SCRIPT = """
            (function(){
              try {
                var closeLabels=/^(close|dismiss|skip|later|maybe later|not now|no thanks|continue without login|\u5173\u95ed|\u53d6\u6d88|\u7a0d\u540e|\u8df3\u8fc7)$/i;
                document.querySelectorAll('[role="dialog"],[aria-modal="true"],.modal,.popup,.dialog,[class*="modal"],[class*="popup"],[class*="dialog"]').forEach(function(dialog){
                  var dialogText=(dialog.innerText||dialog.textContent||'').toLowerCase();
                  dialog.querySelectorAll('button,a,[role="button"],[aria-label],[title],[data-dismiss],[class*="close"],[id*="close"]').forEach(function(control){
                    var rect=control.getBoundingClientRect(), style=getComputedStyle(control);
                    if(rect.width<=0||rect.height<=0||style.display==='none'||style.visibility==='hidden') return;
                    var label=(control.getAttribute('aria-label')||control.getAttribute('title')||control.innerText||control.textContent||'').trim();
                    if(closeLabels.test(label)||/close|dismiss|popup-close|modal-close|dialog-close/i.test(String(control.className||''))) control.click();
                  });
                });
                var videos=Array.prototype.slice.call(document.querySelectorAll('video')).filter(function(v){
                  var r=v.getBoundingClientRect(),s=window.getComputedStyle(v);
                  return r.width>0 && r.height>0 && s.display!=='none' && s.visibility!=='hidden';
                }).sort(function(a,b){
                  return (b.clientWidth*b.clientHeight)-(a.clientWidth*a.clientHeight);
                });
                var candidate=videos.find(function(v){return v.readyState>0;});
                if(candidate){
                  // A configured source can be handed to Media3 before the WebView
                  // starts its own decoder. This avoids a duplicate web player and
                  // lets the native player report playback errors directly.
                  if(candidate.currentSrc || candidate.src){
                    var configuredResult=candidate.play();
                    if(configuredResult && typeof configuredResult.catch==='function') configuredResult.catch(function(){});
                    return;
                  }
                  if(!candidate.paused && candidate.videoWidth>0 && candidate.videoHeight>0) return;
                  var result=candidate.play();
                  if(result && typeof result.catch==='function') result.catch(function(){});
                  return;
                }
                var selectors=['button[aria-label*="play" i]','button[title*="play" i]','[role="button"][aria-label*="play" i]','.txp_btn_play','.iqp-btn-play','.bpx-player-ctrl-play','.mgtv-player-play','.play-btn','.player-play'];
                var button=null;
                for(var i=0;i<selectors.length&&!button;i++){
                  var options=document.querySelectorAll(selectors[i]);
                  for(var j=0;j<options.length;j++){
                    var item=options[j],r=item.getBoundingClientRect(),s=getComputedStyle(item);
                    if(r.width>0&&r.height>0&&s.display!=='none'&&s.visibility!=='hidden'){button=item;break;}
                  }
                }
                if(button) button.click();
              } catch(e) {}
            })();
        """
    }

    private fun resolutionDeadlineMs(): Long =
        networkResolutionDeadlineMs(scriptFirstProvider, fallbackStarted, fallbackPageUrls.size)
}

/** Resolves only the selected provider's selected episode and public media. */
internal object NetworkNormalVideoProcessor {
    private val SCRIPT_FIRST_SITE_IDS = setOf("youku", "iqiyi", "tencent", "mango")

    internal fun mediaReferer(
        providerEpisodeUrl: String,
        activePageUrl: String,
        fromFallbackPage: Boolean,
        providerSiteId: String = ""
    ): String =
        if (providerSiteId == "mango" && providerEpisodeUrl.startsWith("https://www.mgtv.com/", true)) {
            // Mango CDN rejects parser-page Referer with HTTP 400. Avoid a failed
            // first request and its retry by sending the selected episode URL.
            providerEpisodeUrl
        } else if (fromFallbackPage && (activePageUrl.startsWith("http://", true) || activePageUrl.startsWith("https://", true))) {
            activePageUrl
        } else providerEpisodeUrl.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            ?: activePageUrl

    internal fun isClearHlsManifest(body: String): Boolean {
        val content = body.trimStart('\uFEFF', '\r', '\n')
        return content.startsWith("#EXTM3U") &&
            !Regex("(?m)^#EXT-X-(?:SESSION-)?KEY\\b").containsMatchIn(content)
    }

    internal fun isYoukuManifestForEpisode(manifestUrl: String, episodeUrl: String): Boolean {
        if (!NetworkMediaCandidates.isYoukuManifest(manifestUrl)) return false
        val episodeId = Regex("/v_show/id_(X[A-Za-z0-9=]+)\\.html")
            .find(episodeUrl)?.groupValues?.getOrNull(1) ?: return false
        val manifestId = runCatching { URI(manifestUrl).rawQuery.orEmpty() }.getOrDefault("")
            .split('&').firstOrNull { it.startsWith("vid=") }
            ?.substringAfter('=')?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8.name()) }
        return episodeId == manifestId
    }

    /** Script extraction has only two final outcomes; the native player consumes both. */
    internal fun finishScriptExtraction(result: ScriptExtractionResult): ResolvedMedia.Extracted = when (result) {
        is ScriptExtractionResult.Empty -> ResolvedMedia.Empty(result.reason)
        is ScriptExtractionResult.Video -> {
            if (NetworkMediaCandidates.isPublicMedia(result.url)) {
                ResolvedMedia.Direct(result.url, buildMap {
                    put("User-Agent", result.userAgent)
                    put("Referer", result.referer)
                    result.cookie.takeIf(String::isNotBlank)?.let { put("Cookie", it) }
                }, result.sourceId, result.sourceName, result.attemptNumber, result.mimeType,
                    result.drmConfiguration, result.secondaryAudioUrl)
            } else {
                ResolvedMedia.Empty("解析源未返回可供内置播放器播放的有效视频地址。请重试或切换线路。")
            }
        }
    }

    internal fun shouldRetryWithOfficialEpisodeReferer(
        responseCode: Int?,
        currentReferer: String,
        officialEpisodeReferer: String,
        alreadyRetried: Boolean
    ): Boolean = !alreadyRetried && responseCode in setOf(400, 401, 402, 403, 405) &&
        officialEpisodeReferer.startsWith("https://", ignoreCase = true) &&
        currentReferer != officialEpisodeReferer

    internal fun shouldRetryParserAfterAccessFailure(
        error: androidx.media3.common.PlaybackException,
        remainingPages: List<String>
    ): Boolean {
        val responseCode = generateSequence(error.cause) { it.cause }
            .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()?.responseCode
        return shouldRetryParserAfterHttpFailure(responseCode, remainingPages)
    }

    internal fun shouldRetryParserAfterHttpFailure(
        responseCode: Int?,
        remainingPages: List<String>
    ): Boolean = responseCode != null && responseCode in setOf(400, 401, 402, 403) && remainingPages.isNotEmpty()

    internal fun shouldAdvancePastParserHttpFailure(responseCode: Int): Boolean = responseCode in 400..599

    /** Parser pages may redirect to a separate player host. Accept only the active WebView page. */
    internal fun isCurrentParserPageReady(
        activeParserUrl: String,
        callbackUrl: String?,
        currentWebViewUrl: String?,
        failedParserUrl: String?
    ): Boolean {
        if (activeParserUrl.isBlank() || failedParserUrl == activeParserUrl) return false
        val callback = canonicalPageUrl(callbackUrl) ?: return false
        val current = canonicalPageUrl(currentWebViewUrl) ?: return false
        return callback == current
    }

    internal fun isParserChallengeEvidence(evidence: String): Boolean {
        return Regex(
            "just a moment|checking your browser|verify you are human|complete the security check|" +
                "enable javascript and cookies to continue|cloudflare.{0,30}(challenge|verification)",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(evidence)
    }

    private fun canonicalPageUrl(raw: String?): String? = runCatching {
        val uri = java.net.URI(raw?.trim().orEmpty())
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
        java.net.URI(uri.scheme.lowercase(), uri.userInfo, uri.host.lowercase(), uri.port, uri.path, uri.query, null)
            .toASCIIString()
    }.getOrNull()

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    private suspend fun resolveOfficialMedia(site: NetworkSite, episode: NetworkEpisode): ResolvedMedia =
        withContext(Dispatchers.IO) { resolveOfficial(site, episode) }

    /**
     * Automatic playback probes official public media, then a matching cloud episode,
     * and finally hands the official episode page to the ordered parser fallback flow.
     * A manual parser choice runs first; failed web parsing continues through enabled fallbacks.
     */
    suspend fun processNormalVideo(
        context: Context,
        site: NetworkSite,
        episode: NetworkEpisode,
        seriesTitle: String
    ): ResolvedMedia {
        val playbackSite = NetworkCatalog.officialSiteForUrl(episode.pageUrl) ?: site
        if (playbackSite.id == "wsyzy") {
            val siteParsers = NetworkParseSources.choicesForSite(
                NetworkParseSources.enabled(context), playbackSite.id
            )
            val selectedParser = NetworkParseSources.explicitlySelectedId(context)
                ?.let { selectedId -> siteParsers.firstOrNull { it.id == selectedId } }
            return resolveWsyzyMedia(episode.pageUrl, selectedParser)
        }
        val selectedSource = NetworkParseSources.explicitlySelectedId(context)
            ?.let { id -> NetworkParseSources.enabled(context).firstOrNull { it.id == id } }
        if (selectedSource?.kind == ParseKind.WEB_PAGE) {
            return ResolvedMedia.NeedsScript(
                pageUrl = episode.pageUrl,
                reason = "正在使用指定解析线路提取公开媒体地址。"
            )
        }

        val official = if (selectedSource == null) resolveOfficialMedia(playbackSite, episode) else null
        if (official != null && official !is ResolvedMedia.NeedsScript) return official

        return withContext(Dispatchers.IO) {
            val enabledSources = NetworkParseSources.enabled(context)
            val cloudEnabled = enabledSources.any { it.kind == ParseKind.CLOUD }
            val targetEpisode = NetworkCloudLibrary.currentEpisodeNumber(episode.pageUrl, episode.title)
            if (cloudEnabled) {
                val cloudEpisode = runCatching {
                    if (targetEpisode > 0) NetworkCloudLibrary.findEpisode(seriesTitle, targetEpisode)
                    else NetworkCloudLibrary.findExactTitleEpisode(episode.title, seriesTitle)
                }.getOrNull()
                val episodeIdentityMatches = cloudEpisode != null && if (targetEpisode > 0) {
                    NetworkCloudLibrary.currentEpisodeNumber(cloudEpisode.url, cloudEpisode.name) == targetEpisode
                } else {
                    NetworkCloudLibrary.hasExactEpisodeTitleIdentity(cloudEpisode.name, episode.title)
                }
                if (cloudEpisode != null && episodeIdentityMatches &&
                    (cloudEpisode.url.startsWith("http://", true) || cloudEpisode.url.startsWith("https://", true))
                ) {
                    val cloudSource = selectedSource?.takeIf { it.kind == ParseKind.CLOUD }
                        ?: enabledSources.firstOrNull { it.kind == ParseKind.CLOUD }
                    if (NetworkCatalog.isPublicDirectMedia(cloudEpisode.url)) {
                        return@withContext ResolvedMedia.Direct(
                            cloudEpisode.url,
                            NetworkCloudLibrary.mediaHeaders() + ("Referer" to episode.pageUrl),
                            sourceId = cloudSource?.id.orEmpty(),
                            sourceName = cloudSource?.name ?: "无损云解析",
                            attemptNumber = 1
                        )
                    }
                    return@withContext ResolvedMedia.NeedsScript(
                        NetworkCloudLibrary.playerPage(cloudEpisode.url),
                        "正在使用无损云播放器提取当前剧集媒体。"
                    )
                }
            }

            if (selectedSource?.kind == ParseKind.CLOUD) {
                ResolvedMedia.NeedsScript(episode.pageUrl, "指定的云解析线路没有返回该集的公开媒体地址。")
            } else {
                official ?: ResolvedMedia.NeedsScript(episode.pageUrl, "正在按顺序尝试可用解析线路。")
            }
        }
    }

    internal fun resolveWsyzyMedia(
        episodeUrl: String,
        selectedParser: NetworkParseSource?
    ): ResolvedMedia = when {
        selectedParser != null -> ResolvedMedia.NeedsScript(
            pageUrl = selectedParser.pageUrl(episodeUrl),
            reason = "正在使用指定的全网视频解析接口提取当前剧集。"
        )
        NetworkCloudLibrary.isDirectMedia(episodeUrl) -> ResolvedMedia.Direct(
            url = episodeUrl,
            headers = NetworkCloudLibrary.mediaHeaders(),
            sourceId = "wsyzy",
            sourceName = "全网视频",
            attemptNumber = 1,
            mimeType = networkMediaMimeType(episodeUrl).orEmpty()
        )
        else -> ResolvedMedia.NeedsScript(
            pageUrl = NetworkCloudLibrary.playerPage(episodeUrl),
            reason = "正在从全网视频播放器提取当前剧集媒体。"
        )
    }

    /** Re-resolve a stale download URL from the same provider episode. */
    internal suspend fun refreshDownloadMedia(
        context: Context,
        site: NetworkSite,
        episode: NetworkEpisode,
        seriesTitle: String
    ): ResolvedMedia.Direct? = processNormalVideo(context, site, episode, seriesTitle) as? ResolvedMedia.Direct

    internal fun prefersSiteScriptFirst(siteId: String): Boolean = siteId in SCRIPT_FIRST_SITE_IDS

    private fun resolveOfficial(site: NetworkSite, episode: NetworkEpisode): ResolvedMedia {
        val resolution = runCatching { NetworkCatalog.resolveEpisodeMediaResult(site, episode) }
            .getOrDefault(EpisodeMediaResolution())
        Log.i("NetworkWebPlayer", "official-result site=${site.id} direct=${resolution.mediaUrl.isNotBlank()} restricted=${resolution.accessRestriction.isNotBlank()}")
        return classifyResolution(site, episode, resolution)
    }

    internal fun classifyResolution(
        site: NetworkSite,
        episode: NetworkEpisode,
        resolution: EpisodeMediaResolution
    ): ResolvedMedia {
        val providerEpisodeUrl = resolution.resolvedPageUrl.ifBlank { episode.pageUrl }
        val playbackSite = NetworkSites.defaults.firstOrNull { it.id == resolution.providerSiteId }
            ?: NetworkCatalog.officialSiteForUrl(providerEpisodeUrl)
            ?: site
        if (resolution.accessRestriction.isNotBlank()) {
            return ResolvedMedia.NeedsScript(providerEpisodeUrl, resolution.accessRestriction, playbackSite.id)
        }
        val hasPublicBilibiliDashTracks = playbackSite.id == "bilibili" &&
            NetworkSiteSearchAdapters.isBilibiliDashTrack(resolution.mediaUrl) &&
            NetworkSiteSearchAdapters.isBilibiliDashTrack(resolution.audioUrl)
        if (NetworkCatalog.isPublicDirectMedia(resolution.mediaUrl) || hasPublicBilibiliDashTracks) {
            val headers = buildMap {
                put("User-Agent", USER_AGENT)
                put("Referer", providerEpisodeUrl)
                NetworkHttp.cookieHeader(resolution.mediaUrl).takeIf(String::isNotBlank)
                    ?.let { put("Cookie", it) }
                putAll(resolution.headers)
            }
            return ResolvedMedia.Direct(
                url = resolution.mediaUrl,
                headers = headers,
                sourceId = "official-${playbackSite.id}", sourceName = "${playbackSite.name}官方源", attemptNumber = 1,
                secondaryAudioUrl = resolution.audioUrl,
                providerSiteId = playbackSite.id,
                providerEpisodeUrl = providerEpisodeUrl
            )
        }

        if (isSelectedProviderPage(playbackSite, providerEpisodeUrl)) {
            return ResolvedMedia.NeedsScript(
                pageUrl = providerEpisodeUrl,
                reason = "正在通过所选站点页面探测该集的公开媒体地址。",
                providerSiteId = playbackSite.id
            )
        }
        return ResolvedMedia.Empty("未能从所选剧集解析出公开媒体地址，无法在内置播放器中播放。")
    }

    internal fun isSelectedProviderPage(site: NetworkSite, pageUrl: String): Boolean = runCatching {
        val page = URI(pageUrl)
        val home = URI(site.homepage)
        val pageHost = page.host?.lowercase().orEmpty().removePrefix("www.")
        val homeHost = home.host?.lowercase().orEmpty().removePrefix("www.")
        page.scheme.equals("https", ignoreCase = true) && homeHost.isNotBlank() &&
            (pageHost == homeHost || pageHost.endsWith(".$homeHost"))
    }.getOrDefault(false)
}
