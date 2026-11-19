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
    .putExtra(NetworkWebPlayerActivity.EXTRA_TITLE, NetworkEpisodeDisplay.title(seriesTitle, episode))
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
        ArrayList(NetworkParseSources.fallbackWebPages(context, episode.pageUrl))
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
    @Volatile internal var accessRestrictionReason: String = ""
        private set
    private val scanHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val fallbackHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val fallbackPageUrls by lazy { intent.getStringArrayListExtra(EXTRA_FALLBACK_URLS).orEmpty() }
    private val providerEpisodeUrl by lazy { intent.getStringExtra(EXTRA_PROVIDER_EPISODE_URL).orEmpty() }
    private val providerSite by lazy {
        val siteId = intent.getStringExtra(EXTRA_SITE_ID).orEmpty()
        NetworkSites.load(this).firstOrNull { it.id == siteId }
            ?: NetworkSites.defaults.firstOrNull { it.id == siteId }
    }
    private val scriptFirstProvider by lazy { NetworkNormalVideoProcessor.prefersSiteScriptFirst(providerSite?.id.orEmpty()) }
    private val usesSiteScriptFirst get() = scriptFirstProvider && !scriptResolutionFallbackActive
    private val timeoutHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val scriptResolutionFallback = Runnable {
        if (isFinishing || resolvedMediaUrl != null || accessRestrictionReason.isNotBlank() ||
            !scriptFirstProvider || scriptResolutionFallbackActive
        ) return@Runnable
        lifecycleScope.launch {
            val clearManifest = findClearSelectedYoukuManifest()
            if (clearManifest != null) openNativePlayer(clearManifest)
            else resumeAfterSiteScript()
        }
    }

    private fun resumeAfterSiteScript() {
        if (isFinishing || resolvedMediaUrl != null || accessRestrictionReason.isNotBlank() || scriptResolutionFallbackActive) return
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
            showDiagnostic("站点脚本尚未发现媒体，继续检查当前页面的公开播放地址")
        }
    }

    private suspend fun findClearSelectedYoukuManifest(): String? {
        if (providerSite?.id != "youku") return null
        val manifest = requestedMediaCandidates.firstOrNull { candidate ->
            NetworkNormalVideoProcessor.isYoukuManifestForEpisode(candidate, providerEpisodeUrl)
        } ?: return null
        val userAgent = webView.settings.userAgentString
        val cookie = CookieManager.getInstance().getCookie(manifest).orEmpty()
        val clear = withContext(Dispatchers.IO) {
            runCatching {
                val request = NetworkHttp.connect(manifest).userAgent(userAgent)
                    .header("Referer", providerEpisodeUrl).ignoreContentType(true)
                    .maxBodySize(512_000).timeout(8_000)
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
            webView.evaluateJavascript(SILENCE_MEDIA_SCRIPT, null)
            webView.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
            webView.evaluateJavascript(FRAME_MEDIA_SCAN_SCRIPT, null)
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
        val selectedParserId = NetworkParseSources.explicitlySelectedId(this).orEmpty()
        val resumeFallback = intent.getBooleanExtra(EXTRA_START_FALLBACK, false)
        val selectedParserUrl = if (resumeFallback) fallbackPageUrls.firstOrNull() else
            NetworkParseSources.pageUrl(this, selectedParserId, officialEntryUrl)
                .takeUnless { scriptFirstProvider && selectedParserId.isBlank() }
        val initialUrl = selectedParserUrl ?: officialEntryUrl.takeIf { candidate ->
            candidate.startsWith("http://", true) || candidate.startsWith("https://", true)
        } ?: fallbackEntryUrl
        if (!initialUrl.startsWith("http://", true) && !initialUrl.startsWith("https://", true)) {
            finish()
            return
        }
        activePageUrl = initialUrl
        fallbackPageReadyFor = null
        fallbackStarted = selectedParserUrl != null
        scriptResolutionFallbackActive = resumeFallback || (scriptFirstProvider && selectedParserUrl != null)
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
                    if (request.isForMainFrame && activePageUrl !in fallbackPageUrls && isOfficialProviderPage(target)) activePageUrl = target
                    if (!usesSiteScriptFirst && NetworkMediaCandidates.isPublicMedia(target)) {
                        openNativePlayer(target)
                        return true
                    }
                    return !(target.startsWith("http://", true) || target.startsWith("https://", true))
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
                        NetworkAccessMetadata.restrictionForHttpStatus(statusCode)
                            .takeIf(String::isNotBlank)?.let(::reportAccessRestriction)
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
                        if (accessRestrictionReason.isBlank()) {
                            if (isOfficialProviderPage(failedUrl)) {
                                startFallbackPages()
                            } else if (failedUrl in fallbackPageUrls) {
                                scheduleNextFallbackPage(failedUrl, FAILED_PARSER_RETRY_MS)
                            }
                        }
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url in fallbackPageUrls && url != activePageUrl) return
                    if (activePageUrl !in fallbackPageUrls) {
                        url?.takeIf { isOfficialProviderPage(it) || it in fallbackPageUrls }?.let { activePageUrl = it }
                    }
                    val currentFallback = activePageUrl.takeIf { it in fallbackPageUrls }
                    val currentPageReady = currentFallback != null && url != null && sameProviderHost(url, currentFallback)
                    if (currentFallback != null && currentPageReady && fallbackPageReadyFor != currentFallback) {
                        fallbackPageReadyFor = currentFallback
                        // Loading has its own deadline. Give the loaded page a full
                        // probe window for its video element and media requests.
                        scheduleNextFallbackPage(currentFallback)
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
                    // Keep the provider WebView hidden; only extracted media belongs on the player surface.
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
            onMedia = ::openNativePlayer
        ).also { it.install() }
        setContentView(root)
        showDiagnostic("正在连接视频网站并检查公开播放地址")
        val selectedEpisode = selectedEpisodeForResolution()
        if (selectedEpisode != null && NetworkVipVideoProcessor.isVipVideo(selectedEpisode)) {
            launchPendingNativePlayer()
            reportAccessRestriction(NetworkVipVideoProcessor.processVipVideo().reason)
            return
        }
        timeoutHandler.postDelayed(resolutionTimeout, MAX_RESOLUTION_TIME_MS)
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
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })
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
                .putExtra(NetworkPlayerActivity.EXTRA_REFERER, providerEpisodeUrl)
                .putExtra(NetworkPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, providerEpisodeUrl)
                .putExtra(NetworkPlayerActivity.EXTRA_EPISODES, intent.getStringExtra(EXTRA_EPISODES).orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID, intent.getStringExtra(EXTRA_CURRENT_EPISODE_ID).orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_PARSER_PENDING, true)
                .putExtra(NetworkPlayerActivity.EXTRA_PARSER_SESSION_ID, extractionSessionId)
        )
    }

    /** Keep public API and cloud probes off the click path; race them against page extraction. */
    private fun startBackgroundMediaResolution() {
        val site = providerSite ?: return
        val episode = selectedEpisodeForResolution() ?: return
        val seriesTitle = intent.getStringExtra(EXTRA_SERIES_TITLE).orEmpty()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                NetworkMediaResolver.resolve(this@NetworkWebPlayerActivity, site, episode, seriesTitle)
            }
            when (result) {
                is ResolvedMedia.Direct -> openNativePlayer(result)
                is ResolvedMedia.Empty -> reportAccessRestriction(result.reason)
                is ResolvedMedia.NeedsScript -> Unit
            }
        }
    }

    private fun selectedEpisodeForResolution(): NetworkEpisode? {
        val episodeUrl = providerEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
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
        if (fallbackStarted || isFinishing || resolvedMediaUrl != null || accessRestrictionReason.isNotBlank()) return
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
        val providerReferer = providerEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        playbackActivityMonitor.reset()
        webView.loadUrl(firstUrl, mapOf("Referer" to providerReferer))
        scheduleNextFallbackPage(firstUrl)
    }

    private fun scheduleNextFallbackPage(currentUrl: String, delayMs: Long = PARSER_PAGE_TIMEOUT_MS) {
        if (currentUrl != activePageUrl) return
        fallbackHandler.removeCallbacksAndMessages(null)
        val currentIndex = fallbackPageUrls.indexOf(currentUrl)
        if (currentIndex < 0) return
        if (currentIndex >= fallbackPageUrls.lastIndex) {
            fallbackHandler.postDelayed({
                if (isFinishing || resolvedMediaUrl != null || accessRestrictionReason.isNotBlank() || activePageUrl != currentUrl) return@postDelayed
                if (holdRouteForPlayback(currentUrl)) return@postDelayed
                val routeLabel = routeLabelFor(currentUrl, currentIndex)
                val message = "$routeLabel 未发现可公开播放的媒体，可重试或返回选择其他线路"
                finishWithoutVideo(message)
            }, delayMs)
            return
        }
        fallbackHandler.postDelayed({
            if (isFinishing || resolvedMediaUrl != null || accessRestrictionReason.isNotBlank() || activePageUrl != currentUrl) return@postDelayed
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
            scheduleNextFallbackPage(nextUrl)
        }, delayMs)
    }

    /** 当前解析页的“线路N · 解析源名称”，无法匹配时退回线路序号。 */
    private fun routeLabelFor(pageUrl: String, index: Int): String {
        NetworkParseSources.labelForPage(this, providerEpisodeUrl, pageUrl)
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
                FRAME_PLAYBACK_REPORT_SCRIPT,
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
        if (isFinishing || resolvedMediaUrl != null || accessRestrictionReason.isNotBlank()) return
        if (scriptFirstProvider && !scriptResolutionFallbackActive) {
            startScriptResolution()
            return
        }
        if (fallbackPageUrls.isNotEmpty()) {
            startFallbackPages()
            return
        }
        showDiagnostic("尚未发现公开媒体地址，正在启用辅助解析；登录、会员或 DRM 内容仍受网站限制")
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
        if (isFinishing || resolvedMediaUrl != null || accessRestrictionReason.isNotBlank() || scriptResolutionInFlight) return
        scriptResolutionInFlight = true
        scriptResolutionAttempted = true
        fallbackHandler.removeCallbacksAndMessages(null)
        // Bound the whole attempt, including a slow userscript download.
        // Otherwise the seven parser pages may never be reached before timeout.
        fallbackHandler.postDelayed(scriptResolutionFallback, SCRIPT_RESOLUTION_TIMEOUT_MS + PROVIDER_PAGE_LOAD_GRACE_MS)
        try {
            showDiagnostic("正在使用站点脚本解析，继续检查登录、会员或 DRM 限制")
            val code = try {
                NetworkScriptLoader.load(this)
            } catch (error: Exception) {
                Log.w(TAG, "userscript load failed", error)
                null
            }
            if (scriptResolutionFallbackActive || isFinishing || resolvedMediaUrl != null || accessRestrictionReason.isNotBlank()) return
            if (code == null) {
                fallbackHandler.removeCallbacks(scriptResolutionFallback)
                scriptResolutionFallbackActive = true
                scanHandler.removeCallbacks(scanRunnable)
                scanHandler.post(scanRunnable)
                if (fallbackPageUrls.isNotEmpty()) {
                    showDiagnostic("站点脚本暂不可用，正在尝试已启用的辅助解析线路；登录、会员或 DRM 内容仍按网站要求访问")
                    startFallbackPages()
                } else {
                    showDiagnostic("站点脚本暂不可用且没有启用辅助解析线路，请检查网络或解析设置；登录、会员或 DRM 内容仍按网站要求访问")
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
        accessRestrictionReason = ""
        validatedYoukuManifestUrl = null
        siteScriptPageReady = false
        extractionFinished = false
        playbackActivityMonitor.reset()
        NetworkParserUiState.retryExtraction(extractionSessionId)
        scanHandler.post(scanRunnable)
        timeoutHandler.removeCallbacks(resolutionTimeout)
        timeoutHandler.postDelayed(resolutionTimeout, MAX_RESOLUTION_TIME_MS)
        fallbackHandler.removeCallbacksAndMessages(null)
        requestedMediaCandidates.clear()
        val episodeUrl = providerEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        val selectedId = NetworkParseSources.explicitlySelectedId(this).orEmpty()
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

    private fun reportAccessRestriction(reason: String) {
        accessRestrictionReason = reason
        Log.i(TAG, "access-restricted")
        finishWithoutVideo(reason)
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
        val site = providerSite ?: return sameProviderHost(pageUrl, providerEpisodeUrl)
        return NetworkCatalog.isOfficialSitePage(site, pageUrl)
    }

    private fun sameProviderHost(pageUrl: String, selectedEpisodeUrl: String): Boolean = runCatching {
        val pageHost = java.net.URI(pageUrl).host?.lowercase()?.removePrefix("www.")
        val selectedHost = java.net.URI(selectedEpisodeUrl).host?.lowercase()?.removePrefix("www.")
        pageHost != null && selectedHost != null && pageHost == selectedHost
    }.getOrDefault(false)

    private inner class MediaCandidateBridge {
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
            if (!payload.optBoolean("selectedPageVideo")) return
            val resources = payload.optJSONArray("resources") ?: return
            val activeVideo = payload.optString("activeVideo").takeIf(String::isNotBlank) ?: return
            val urls = if (usesSiteScriptFirst) {
                // A resource request alone may be an advert or another episode.
                // A short pre-roll advert is not the selected episode. Only
                // promote a playing long-form element while the script has priority.
                if (!payload.optBoolean("selectedPagePlaying") || !payload.optBoolean("selectedPageLongForm")) return
                NetworkMediaCandidates.select(activeVideo, emptyList())
            } else NetworkMediaCandidates.select(
                activeVideo,
                (0 until resources.length()).map { resources.optString(it) } + requestedMediaCandidates.toList()
            )
            if (urls.isEmpty()) return
            Log.i(TAG, "media-scan candidates=${urls.size} active=${payload.optString("activeVideo").isNotBlank()}")
            runOnUiThread { openNativePlayer(urls.first()) }
        }

        @JavascriptInterface
        fun onAccessRestricted(reason: String) {
            runOnUiThread {
                if (resolvedMediaUrl == null && !isFinishing && isOfficialProviderPage(activePageUrl)) {
                    reportAccessRestriction(reason.take(240))
                }
            }
        }
    }

    private fun openNativePlayer(mediaUrl: String) = openNativePlayer(mediaUrl, emptyMap())

    private fun openNativePlayer(media: ResolvedMedia.Direct) = openNativePlayer(media.url, media.headers)

    private fun openNativePlayer(mediaUrl: String, mediaHeaders: Map<String, String>) {
        if (resolvedMediaUrl != null || extractionFinished || isFinishing || !NetworkMediaCandidates.isPublicMedia(mediaUrl)) return
        if (NetworkMediaCandidates.isYoukuManifest(mediaUrl) && validatedYoukuManifestUrl != mediaUrl) return
        resolvedMediaUrl = mediaUrl
        timeoutHandler.removeCallbacks(resolutionTimeout)
        fallbackHandler.removeCallbacks(scriptResolutionFallback)
        fallbackHandler.removeCallbacksAndMessages(null)
        logPlaybackRoute("native-player-start", mediaUrl)
        scanHandler.removeCallbacks(scanRunnable)
        showDiagnostic("已提取播放地址，正在打开内置播放器")
        val attemptedPage = fallbackPageUrls.indexOf(activePageUrl)
        val officialEpisodePageUrl = providerEpisodeUrl.ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        val referer = mediaHeaders["Referer"] ?: NetworkNormalVideoProcessor.mediaReferer(
            officialEpisodePageUrl,
            activePageUrl.ifBlank { webView.url.orEmpty() },
            attemptedPage >= 0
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
            fromFallbackPage = attemptedPage >= 0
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
        private const val PARSER_PAGE_TIMEOUT_MS = 5_000L
        private const val PLAYBACK_RECHECK_MS = 8_000L
        private const val SCRIPT_RESOLUTION_TIMEOUT_MS = 12_000L
        private const val PROVIDER_PAGE_LOAD_GRACE_MS = 8_000L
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
                document.querySelectorAll('video,audio').forEach(function(media){media.muted=true;media.volume=0;});
                var dialogs=document.querySelectorAll('[role="dialog"],[aria-modal="true"],.modal,.popup,.dialog,[class*="modal"],[class*="popup"],[class*="dialog"],[class*="download"],[id*="modal"],[id*="popup"],[id*="download"]');
                var loginRequired=false;
                var pageText=(document.body && (document.body.innerText||document.body.textContent)||'').toLowerCase();
                if(/(?:\u5df2\u9650\u5236\u64ad\u653e|\u64ad\u653e\u53d7\u9650|\u8d26\u53f7.{0,12}\u53d7\u9650|\u56e0\u7248\u6743.{0,12}\u65e0\u6cd5\u64ad\u653e|\u5185\u5bb9\u4e0d\u53ef\u5728\u5f53\u524d\u5730\u533a\u64ad\u653e|playback restricted|content unavailable in your region)/i.test(pageText)){
                  if(window.OmniMediaResolver) window.OmniMediaResolver.onAccessRestricted('\u8be5\u89c6\u9891\u88ab\u89c6\u9891\u7f51\u7ad9\u9650\u5236\u64ad\u653e');
                  return;
                }
                if(/(?:\u767b\u5f55\u540e\u89c2\u770b|\u767b\u5f55\u540e\u7ee7\u7eed|\u8bf7\u5148\u767b\u5f55|\u9700\u8981\u767b\u5f55|\u4f1a\u5458\u4e13\u4eab|vip\u4e13\u4eab|\u5f00\u901a(?:vip|\u4f1a\u5458).{0,8}(?:\u89c2\u770b|\u64ad\u653e|\u89e3\u9501)|\u4ed8\u8d39\u89c2\u770b|vip only|sign in to watch|log in to watch|login required)/i.test(pageText)){
                  if(window.OmniMediaResolver) window.OmniMediaResolver.onAccessRestricted('\u8be5\u5185\u5bb9\u9700\u8981\u767b\u5f55\u6216\u4f1a\u5458\u6743\u9650\uff0c\u65e0\u6cd5\u63d0\u53d6\u4e3a\u516c\u5f00\u64ad\u653e\u5730\u5740');
                  return;
                }
                dialogs.forEach(function(dialog){
                  var dialogText=(dialog.innerText||dialog.textContent||'').toLowerCase();
                  var requiresLogin=/登录后观看|登录后继续|请先登录|需要登录|会员专享|vip only|sign in to watch|log in to watch|login required/i.test(dialogText);
                  if(requiresLogin){
                    loginRequired=true;
                    if(window.OmniMediaResolver) window.OmniMediaResolver.onAccessRestricted('该内容需要登录或会员权限，无法提取为公开播放地址');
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
                if(loginRequired) return;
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

        /** Scan visible same-origin player frames while retaining the selected page's access gates. */
        private const val FRAME_MEDIA_SCAN_SCRIPT = """
            (function(){
              try {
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
                  if(/(?:\u5df2\u9650\u5236\u64ad\u653e|\u64ad\u653e\u53d7\u9650|\u4f1a\u5458\u4e13\u4eab|vip\u4e13\u4eab|\u767b\u5f55\u540e\u89c2\u770b|\u9700\u8981\u767b\u5f55|\u4ed8\u8d39\u89c2\u770b|vip only|login required)/i.test(text)){
                    if(window.OmniMediaResolver) window.OmniMediaResolver.onAccessRestricted('\u8be5\u5267\u96c6\u9700\u8981\u7f51\u7ad9\u6388\u6743\uff0c\u65e0\u6cd5\u63d0\u53d6\u4e3a\u516c\u5f00\u5a92\u4f53');
                    return;
                  }
                  doc.querySelectorAll('video,audio').forEach(function(media){media.muted=true;media.volume=0;});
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
              } catch(e) {}
            })();
        """

        /**
         * Reports audible playback from inside every frame. Cross-origin player
         * iframes are invisible to the main-document scanners, so without this
         * the parser page looks idle while its iframe already outputs sound.
         * Only unmuted, audible elements count: muted autoplay adverts must not
         * pin the route forever.
         */
        private const val FRAME_PLAYBACK_REPORT_SCRIPT = """
            (function(){
              function silence(root){
                try {
                  var nodes=root.querySelectorAll('video,audio');
                  for(var i=0;i<nodes.length;i++){
                    if(!nodes[i].muted) nodes[i].muted=true;
                    if(nodes[i].volume!==0) nodes[i].volume=0;
                  }
                } catch(e) {}
              }
              silence(document);
              if(!window.__omniSilenceObserver){
                window.__omniSilenceObserver=true;
                try {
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
                } catch(e) {}
              }
              if(window.__omniFramePlaybackReporter) return;
              window.__omniFramePlaybackReporter=true;
              var isSubFrame=false;
              try { isSubFrame = window.top !== window; } catch(e) { isSubFrame = true; }
              if(!isSubFrame) return;
              var frameId='frame-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2);
              function report(){
                var playing=false;
                try {
                  var nodes=document.querySelectorAll('video,audio');
                  for(var i=0;i<nodes.length;i++){
                    var media=nodes[i];
                    if(!media.paused&&!media.ended&&!media.muted&&(media.volume||0)>0&&media.readyState>=2){playing=true;break;}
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

        /** Starts the selected page's player only after the page-level access checks pass. */
        private const val START_SELECTED_EPISODE_SCRIPT = """
            (function(){
              try {
                var closeLabels=/^(close|dismiss|skip|later|maybe later|not now|no thanks|continue without login|\u5173\u95ed|\u53d6\u6d88|\u7a0d\u540e|\u8df3\u8fc7)$/i;
                var loginRequired=false;
                var pageText=(document.body && (document.body.innerText||document.body.textContent)||'').toLowerCase();
                if(/(?:\u767b\u5f55\u540e\u89c2\u770b|\u767b\u5f55\u540e\u7ee7\u7eed|\u8bf7\u5148\u767b\u5f55|\u9700\u8981\u767b\u5f55|\u4f1a\u5458\u4e13\u4eab|vip\u4e13\u4eab|\u5f00\u901a(?:vip|\u4f1a\u5458).{0,8}(?:\u89c2\u770b|\u64ad\u653e|\u89e3\u9501)|\u4ed8\u8d39\u89c2\u770b|vip only|sign in to watch|log in to watch|login required)/i.test(pageText)){
                  if(window.OmniMediaResolver) window.OmniMediaResolver.onAccessRestricted('\u8be5\u5185\u5bb9\u9700\u8981\u767b\u5f55\u6216\u4f1a\u5458\u6743\u9650\uff0c\u65e0\u6cd5\u63d0\u53d6\u4e3a\u516c\u5f00\u64ad\u653e\u5730\u5740');
                  return;
                }
                document.querySelectorAll('[role="dialog"],[aria-modal="true"],.modal,.popup,.dialog,[class*="modal"],[class*="popup"],[class*="dialog"]').forEach(function(dialog){
                  var dialogText=(dialog.innerText||dialog.textContent||'').toLowerCase();
                  if(/\u767b\u5f55\u540e\u89c2\u770b|\u767b\u5f55\u540e\u7ee7\u7eed|\u8bf7\u5148\u767b\u5f55|\u9700\u8981\u767b\u5f55|\u4f1a\u5458\u4e13\u4eab|vip only|sign in to watch|log in to watch|login required/i.test(dialogText)){
                    loginRequired=true;
                    if(window.OmniMediaResolver) window.OmniMediaResolver.onAccessRestricted('\u8be5\u5185\u5bb9\u9700\u8981\u767b\u5f55\u6216\u4f1a\u5458\u6743\u9650\uff0c\u65e0\u6cd5\u63d0\u53d6\u4e3a\u516c\u5f00\u64ad\u653e\u5730\u5740');
                    return;
                  }
                  dialog.querySelectorAll('button,a,[role="button"],[aria-label],[title],[data-dismiss],[class*="close"],[id*="close"]').forEach(function(control){
                    var rect=control.getBoundingClientRect(), style=getComputedStyle(control);
                    if(rect.width<=0||rect.height<=0||style.display==='none'||style.visibility==='hidden') return;
                    var label=(control.getAttribute('aria-label')||control.getAttribute('title')||control.innerText||control.textContent||'').trim();
                    if(closeLabels.test(label)||/close|dismiss|popup-close|modal-close|dialog-close/i.test(String(control.className||''))) control.click();
                  });
                });
                if(loginRequired) return;
                var videos=Array.prototype.slice.call(document.querySelectorAll('video')).filter(function(v){
                  var r=v.getBoundingClientRect(),s=window.getComputedStyle(v);
                  return r.width>0 && r.height>0 && s.display!=='none' && s.visibility!=='hidden';
                }).sort(function(a,b){
                  return (b.clientWidth*b.clientHeight)-(a.clientWidth*a.clientHeight);
                });
                var candidate=videos.find(function(v){return v.readyState>0;});
                if(candidate){
                  candidate.muted=true;
                  candidate.volume=0;
                  // A configured source can be handed to Media3 before the WebView
                  // starts its own decoder. This avoids a duplicate web player and
                  // lets the native player surface auth/DRM restrictions directly.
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
}

/** Resolves only the selected provider's selected episode and public media. */
internal object NetworkNormalVideoProcessor {
    private val SCRIPT_FIRST_SITE_IDS = setOf("youku", "iqiyi", "tencent", "mango")

    internal fun mediaReferer(providerEpisodeUrl: String, activePageUrl: String, fromFallbackPage: Boolean): String =
        if (fromFallbackPage && (activePageUrl.startsWith("http://", true) || activePageUrl.startsWith("https://", true))) {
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
                })
            } else {
                ResolvedMedia.Empty("解析源未返回可供内置播放器播放的有效视频地址。请重试或切换线路。")
            }
        }
    }

    internal fun shouldRetryParserAfterAccessFailure(
        error: androidx.media3.common.PlaybackException,
        fromFallbackPage: Boolean,
        remainingPages: List<String>
    ): Boolean {
        if (!fromFallbackPage || remainingPages.isEmpty()) return false
        val responseCode = generateSequence(error.cause) { it.cause }
            .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()?.responseCode
        return responseCode != null && responseCode in 401..403
    }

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
        val selectedSource = NetworkParseSources.explicitlySelectedId(context)
            ?.let { id -> NetworkParseSources.enabled(context).firstOrNull { it.id == id } }
        if (selectedSource?.kind == ParseKind.WEB_PAGE) {
            return ResolvedMedia.NeedsScript(
                pageUrl = episode.pageUrl,
                reason = "正在使用指定解析线路提取公开媒体地址。"
            )
        }

        if (selectedSource == null && prefersSiteScriptFirst(site.id)) {
            return ResolvedMedia.NeedsScript(
                pageUrl = episode.pageUrl,
                reason = "姝ｅ湪浣跨敤绔欑偣鑴氭湰鎻愬彇鍏紑瑙嗛銆?"
            )
        }

        val official = if (selectedSource == null) resolveOfficialMedia(site, episode) else null
        if (official != null && official !is ResolvedMedia.NeedsScript) return official

        return withContext(Dispatchers.IO) {
            val enabledSources = NetworkParseSources.enabled(context)
            val cloudEnabled = enabledSources.any { it.kind == ParseKind.CLOUD }
            val targetEpisode = NetworkCloudLibrary.currentEpisodeNumber(episode.pageUrl, episode.title)
            if (targetEpisode > 0 && cloudEnabled) {
                val cloudEpisode = runCatching {
                    NetworkCloudLibrary.findEpisode(seriesTitle, targetEpisode)
                }.getOrNull()
                if (cloudEpisode != null &&
                    !NetworkCatalog.isVipRequired(cloudEpisode.name) &&
                    NetworkCloudLibrary.currentEpisodeNumber(cloudEpisode.url, cloudEpisode.name) == targetEpisode &&
                    NetworkCatalog.isPublicDirectMedia(cloudEpisode.url)
                ) {
                    return@withContext ResolvedMedia.Direct(
                        cloudEpisode.url,
                        NetworkCloudLibrary.mediaHeaders() + ("Referer" to episode.pageUrl)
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
        if (resolution.accessRestriction.isNotBlank()) {
            return ResolvedMedia.Empty(resolution.accessRestriction)
        }
        if (NetworkCatalog.isPublicDirectMedia(resolution.mediaUrl)) {
            return ResolvedMedia.Direct(
                url = resolution.mediaUrl,
                headers = mapOf("User-Agent" to USER_AGENT, "Referer" to episode.pageUrl)
            )
        }

        if (isSelectedProviderPage(site, episode.pageUrl)) {
            return ResolvedMedia.NeedsScript(
                pageUrl = episode.pageUrl,
                reason = "正在通过所选站点页面探测该集的公开媒体地址。"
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
