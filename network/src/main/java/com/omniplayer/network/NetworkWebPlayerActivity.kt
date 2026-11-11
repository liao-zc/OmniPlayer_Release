package com.omniplayer.network

import com.omniplayer.network.model.NetworkRecord

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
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
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class NetworkWebPlayerActivity : ComponentActivity() {
    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private var runtime: NetworkUserScriptRuntime? = null
    private var resolvedMediaUrl: String? = null
    private var accessLimitReported = false
    private var webCustomView: View? = null
    private var webCustomViewCallback: WebChromeClient.CustomViewCallback? = null
    private lateinit var status: TextView
    private lateinit var diagnostic: TextView
    private val scanHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val diagnosticHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val scanRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || resolvedMediaUrl != null || !::webView.isInitialized) return
            webView.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
            scanHandler.postDelayed(this, 700L)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val scriptSource = NetworkScriptConfig.load(this)
        val userAgent = if (scriptSource.desktopUserAgent) DESKTOP_USER_AGENT else MOBILE_USER_AGENT
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        webView = WebView(this).apply {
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
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url?.toString() ?: return true
                    if (NetworkMediaCandidates.isPublicMedia(target)) {
                        openNativePlayer(target)
                        return true
                    }
                    return !(target.startsWith("http://", true) || target.startsWith("https://", true))
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    android.util.Log.i("NetworkWebPlayback", "official page loaded host=${runCatching { java.net.URI(url.orEmpty()).host.orEmpty() }.getOrDefault("")}")
                    runtime?.injectCurrentPage()
                    view?.evaluateJavascript(START_PUBLIC_VIDEO_SCRIPT, null)
                    view?.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
                    view?.evaluateJavascript(PAGE_PLAYBACK_DIAGNOSTIC) { result ->
                        android.util.Log.i("NetworkWebPlayback", "page playback state=$result")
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
                    if (view == null) {
                        callback?.onCustomViewHidden()
                        return
                    }
                    if (webCustomView != null) {
                        callback?.onCustomViewHidden()
                        return
                    }
                    webCustomView = view
                    webCustomViewCallback = callback
                    webView.visibility = View.GONE
                    root.addView(
                        view,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    status.text = "\u6b63\u5728\u8bfb\u53d6\u5b98\u65b9\u64ad\u653e\u5668\u7684\u516c\u5f00\u89c6\u9891\u6d41"
                    webView.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
                }

                override fun onHideCustomView() {
                    hideWebCustomView()
                }
            }
        }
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
        status = TextView(this).apply {
            text = "\u6b63\u5728\u8bfb\u53d6\u5b98\u65b9\u516c\u5f00\u89c6\u9891\u6d41\uff1b\u6210\u529f\u540e\u5c06\u5207\u6362\u5230 App \u5185\u7f6e\u64ad\u653e\u5668"
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(0xAA000000.toInt())
            setPadding(14, 10, 14, 10)
            setOnClickListener { finish() }
        }
        root.addView(
            status,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = 28
                leftMargin = 12
                rightMargin = 12
            }
        )
        diagnostic = TextView(this).apply {
            textSize = 11f
            setTextColor(0xFFB0BEC5.toInt())
            setBackgroundColor(0xCC000000.toInt())
            setPadding(12, 6, 12, 6)
            visibility = View.GONE
        }
        root.addView(
            diagnostic,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = 86
                leftMargin = 12
                rightMargin = 12
            }
        )
        setContentView(root)
        val referer = intent.getStringExtra(EXTRA_REFERER).orEmpty()
        if (referer.isBlank()) webView.loadUrl(url) else webView.loadUrl(url, mapOf("Referer" to referer))
        // Keep media discovery independent from the optional user script. The
        // official player can begin loading only after its page has hydrated.
        scanHandler.post(scanRunnable)
        lifecycleScope.launch {
            val code = NetworkScriptLoader.load(this@NetworkWebPlayerActivity)
            if (code != null) {
                runtime?.start(code, scriptSource.displayValue.ifBlank { "default" })
                webView.evaluateJavascript(MEDIA_SCAN_SCRIPT, null)
            } else {
                status.text = "\u811a\u672c\u52a0\u8f7d\u5931\u8d25\uff0c\u4ecd\u53ef\u4ece\u5b98\u65b9\u64ad\u653e\u5668\u8bfb\u53d6\u516c\u5f00\u89c6\u9891\u6d41"
                showDiagnostic("\u811a\u672c\u52a0\u8f7d\u5931\u8d25\uff0c\u6b63\u5728\u4f7f\u7528\u5185\u7f6e\u5a92\u4f53\u68c0\u6d4b")
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webCustomView != null) hideWebCustomView()
                else if (webView.canGoBack()) webView.goBack() else finish()
            }
        })
    }

    private fun hideWebCustomView() {
        val view = webCustomView ?: return
        root.removeView(view)
        webCustomView = null
        webCustomViewCallback?.onCustomViewHidden()
        webCustomViewCallback = null
        webView.visibility = View.VISIBLE
    }

    private fun showDiagnostic(message: String) {
        if (!::diagnostic.isInitialized) return
        diagnostic.text = message
        diagnostic.visibility = View.VISIBLE
        diagnosticHandler.removeCallbacksAndMessages(null)
        diagnosticHandler.postDelayed({
            if (::diagnostic.isInitialized) diagnostic.visibility = View.GONE
        }, 8000L)
    }

    private inner class MediaCandidateBridge {
        @JavascriptInterface
        fun onOfficialPlaybackRestricted() {
            if (accessLimitReported) return
            accessLimitReported = true
            runOnUiThread {
                if (!isFinishing) {
        status.text = "\u5df2\u83b7\u53d6\u516c\u5f00\u64ad\u653e\u5730\u5740\uff0c\u6b63\u5728\u6253\u5f00 App \u5185\u7f6e\u64ad\u653e\u5668"
                    showDiagnostic("未绕过站点的登录、会员或版权限制")
                }
            }
        }

        @JavascriptInterface
        fun onCandidates(json: String) {
            val payload = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            if (!payload.optBoolean("playing")) return
            val resources = payload.optJSONArray("resources") ?: return
            val urls = NetworkMediaCandidates.select(
                payload.optString("activeVideo").takeIf(String::isNotBlank),
                (0 until resources.length()).map { resources.optString(it) }
            )
            android.util.Log.i("NetworkWebPlayback", "active public media candidates=${urls.size}")
            if (urls.isEmpty()) return
            runOnUiThread { openNativePlayer(urls.first()) }
        }
    }

    private fun openNativePlayer(mediaUrl: String) {
        if (resolvedMediaUrl != null || isFinishing || !NetworkMediaCandidates.isPublicMedia(mediaUrl)) return
        android.util.Log.i("NetworkWebPlayback", "switching to built-in player with public media")
        resolvedMediaUrl = mediaUrl
        scanHandler.removeCallbacks(scanRunnable)
        status.text = "\u5df2\u83b7\u53d6\u516c\u5f00\u64ad\u653e\u5730\u5740\uff0c\u6b63\u5728\u6253\u5f00 App \u5185\u7f6e\u64ad\u653e\u5668"
        val pageUrl = webView.url.orEmpty().ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "\u7f51\u7edc\u89c6\u9891" }
        val siteName = intent.getStringExtra(EXTRA_SITE).orEmpty()
        val poster = intent.getStringExtra(EXTRA_POSTER).orEmpty()
        val episodeId = intent.getStringExtra(EXTRA_CURRENT_EPISODE_ID).orEmpty().ifBlank { mediaUrl }
        val record = NetworkRecord(episodeId, title, mediaUrl, siteName, poster)
        NetworkLibrary.addToPlaylist(this, record)
        NetworkLibrary.recordHistory(this, record)
        val playerIntent = android.content.Intent(this, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, mediaUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, title)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, siteName)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, intent.getStringExtra(EXTRA_SITE_ID).orEmpty())
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, intent.getBooleanExtra(EXTRA_TEST_HOLD, false))
            .putExtra(NetworkPlayerActivity.EXTRA_POSTER, poster)
            .putExtra(NetworkPlayerActivity.EXTRA_REFERER, pageUrl)
            .putExtra(
                NetworkPlayerActivity.EXTRA_COOKIE,
                CookieManager.getInstance().getCookie(mediaUrl)
                    ?: CookieManager.getInstance().getCookie(pageUrl).orEmpty()
            )
            .putExtra(NetworkPlayerActivity.EXTRA_USER_AGENT, webView.settings.userAgentString)
            .putExtra(NetworkPlayerActivity.EXTRA_EPISODES, intent.getStringExtra(EXTRA_EPISODES).orEmpty())
            .putExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID, intent.getStringExtra(EXTRA_CURRENT_EPISODE_ID).orEmpty())
        startActivity(playerIntent)
        finish()
    }

    override fun onDestroy() {
        scanHandler.removeCallbacksAndMessages(null)
        diagnosticHandler.removeCallbacksAndMessages(null)
        runtime?.release()
        hideWebCustomView()
        runCatching {
            root.removeView(webView)
            webView.stopLoading()
            webView.removeJavascriptInterface("OmniMediaResolver")
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        fun playbackIntent(
            context: android.content.Context,
            pageUrl: String,
            title: String,
            siteName: String,
            siteId: String,
            poster: String,
            episodes: String,
            currentEpisodeId: String
        ): android.content.Intent = android.content.Intent(context, NetworkWebPlayerActivity::class.java)
            .putExtra(EXTRA_URL, pageUrl)
            .putExtra(EXTRA_REFERER, pageUrl)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_SITE, siteName)
            .putExtra(EXTRA_SITE_ID, siteId)
            .putExtra(EXTRA_POSTER, poster)
            .putExtra(EXTRA_EPISODES, episodes)
            .putExtra(EXTRA_CURRENT_EPISODE_ID, currentEpisodeId)

        const val EXTRA_URL = "network-web-url"
        const val EXTRA_TITLE = "network-web-title"
        const val EXTRA_REFERER = "network-web-referer"
        const val EXTRA_SITE = "network-web-site"
        const val EXTRA_SITE_ID = "network-web-site-id"
        const val EXTRA_POSTER = "network-web-poster"
        const val EXTRA_EPISODES = "network-web-episodes"
        const val EXTRA_CURRENT_EPISODE_ID = "network-web-current-episode-id"
        const val EXTRA_TEST_HOLD = NetworkPlayerActivity.EXTRA_TEST_HOLD

        private const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        private const val MEDIA_SCAN_SCRIPT = """
            (function(){
              try {
                var closeLabels=/^(?:×|✕|✖|close|dismiss|skip|cancel|later|not now|关闭|關閉|稍后|稍後|暂不|暫不)$/i;
                document.querySelectorAll('[role=dialog],[aria-modal=true],[class*=modal],[class*=popup],[class*=dialog],[id*=modal],[id*=popup]').forEach(function(layer){
                  var style=getComputedStyle(layer);
                  if(style.display==='none'||style.visibility==='hidden'||Number(style.opacity)===0)return;
                  layer.querySelectorAll('button,a,[role=button],[aria-label],[title]').forEach(function(button){
                    var label=(button.innerText||button.getAttribute('aria-label')||button.title||'').trim();
                    if(closeLabels.test(label))button.click();
                  });
                });
                var activeVideo=null;
                var pageText=(document.body && document.body.innerText || '').replace(/\s+/g,'');
                if(/\u6253\u5f00app.{0,12}\u5b8c\u6574\u89c6\u9891|\u6253\u5f00app.{0,12}\u89c2\u770b|\u8bf7\u767b\u5f55\u540e\u89c2\u770b|\u5f00\u901a\u4f1a\u5458\u540e\u89c2\u770b|openapp.{0,12}fullvideo|login.{0,12}towatch/i.test(pageText) && window.OmniMediaResolver) window.OmniMediaResolver.onOfficialPlaybackRestricted();
                document.querySelectorAll('video').forEach(function(v){
                  if(!activeVideo && !v.paused && v.readyState >= 2 && v.videoWidth > 0 && v.videoHeight > 0)
                    activeVideo=v.currentSrc || v.src || '';
                });
                if(!activeVideo) return;
                var urls=[];
                performance.getEntriesByType('resource').forEach(function(r){
                  if(/\.(m3u8|mpd|mp4|m4v|webm|mov|mkv|avi|flv|ogv|3gp)(?:$|[?#])/i.test(r.name)) urls.push(r.name);
                });
                var seen=Object.create(null);
                urls=urls.filter(function(u){return u && !seen[u] && (seen[u]=1)});
                if(window.OmniMediaResolver) window.OmniMediaResolver.onCandidates(JSON.stringify({playing:true,activeVideo:activeVideo,resources:urls}));
              } catch(e) {}
            })();
        """

        private const val START_PUBLIC_VIDEO_SCRIPT = """
            (function(){
              try {
                document.querySelectorAll('video').forEach(function(video){
                  if (video.readyState < 2 && video.paused) {
                    var result = video.play();
                    if (result && typeof result.catch === 'function') result.catch(function(){});
                  }
                });
              } catch(e) {}
            })();
        """

        private const val PAGE_PLAYBACK_DIAGNOSTIC = """
            (function(){
              try {
                return JSON.stringify({
                  title:document.title,
                  videos:Array.from(document.querySelectorAll('video')).slice(0,4).map(function(v){return {src:(v.currentSrc||v.src||'').slice(0,40),paused:v.paused,ready:v.readyState,width:v.videoWidth,height:v.videoHeight}}),
                  buttons:Array.from(document.querySelectorAll('button,[role=button]')).slice(0,8).map(function(b){return (b.innerText||b.getAttribute('aria-label')||b.title||'').trim().slice(0,30)})
                });
              } catch(e) { return String(e); }
            })();
        """
    }
}
