package com.omniplayer.network

import com.omniplayer.network.model.*

import android.app.Activity
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import kotlin.coroutines.resume

/** Renders an official public search page off-screen when its native search adapter has no results. */
internal class NetworkOfficialSearchRenderer(
    private val activity: Activity,
    private val site: NetworkSite
) {
    internal data class RenderedPage(val videos: List<NetworkVideo>, val nextPageUrl: String)

    suspend fun search(pageUrl: String): List<NetworkVideo> = searchPage(pageUrl).videos

    suspend fun searchPage(pageUrl: String): RenderedPage = withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine { continuation ->
            val container = activity.findViewById<ViewGroup>(android.R.id.content)
            val webView = WebView(activity).apply {
                setBackgroundColor(Color.TRANSPARENT)
                alpha = 0f
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                isClickable = false
                isFocusable = false
                settings.userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadsImagesAutomatically = false
                settings.blockNetworkImage = true
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean = false
                }
            }
            // Keep a real viewport so SPA search cards and IntersectionObserver work.
            // Place the transparent renderer below the visible Compose content.
            val layout = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            container.addView(webView, 0, layout)
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            var finished = false
            var deadline = 0L
            lateinit var poll: Runnable
            lateinit var timeout: Runnable
            fun cleanup(result: RenderedPage) {
                if (finished) return
                finished = true
                handler.removeCallbacks(poll)
                handler.removeCallbacks(timeout)
                webView.stopLoading()
                container.removeView(webView)
                webView.destroy()
                if (continuation.isActive) continuation.resume(result)
            }
            poll = Runnable {
                if (finished) return@Runnable
                val js = """
                    (function() {
                      var label = function(anchor) {
                        var image = anchor.querySelector('img');
                        return (anchor.getAttribute('title') || anchor.innerText || (image && image.alt) || '').trim();
                      };
                      var providerId = ${org.json.JSONObject.quote(site.id)};
                      var isVideoLink = function(anchor) {
                        var title = label(anchor);
                        if (title.length < 2 || /^\d{1,2}:\d{2}$/.test(title)) return false;
                        try {
                          var url = new URL(anchor.href);
                          if (url.protocol !== 'https:') return false;
                          var host = url.hostname.toLowerCase();
                          var path = url.pathname;
                          switch (providerId) {
                            case 'youku': return (host === 'youku.com' || host.endsWith('.youku.com')) && /\/(v_show|show_page)\//.test(path);
                            case 'iqiyi': return (host === 'iqiyi.com' || host.endsWith('.iqiyi.com')) && /\/(a|v|w)_[A-Za-z0-9]+\.html$/.test(path);
                            case 'tencent': return host === 'v.qq.com' && /^\/(x\/(cover|page)|video)\//.test(path);
                            case 'mango': return (host === 'mgtv.com' || host.endsWith('.mgtv.com')) && /\/b\/\d+\/\d+/.test(path);
                            case 'bilibili': return (host === 'bilibili.com' || host.endsWith('.bilibili.com')) &&
                              (/\/video\/BV[0-9A-Za-z]+/.test(path) || /\/bangumi\/play\/(ss|ep)\d+/.test(path));
                            default: return false;
                          }
                        } catch (ignored) { return false; }
                      };
                      var rows = Array.from(document.querySelectorAll('a[href]'))
                        .filter(isVideoLink).map(function(anchor) {
                          var image = anchor.querySelector('img') || anchor.parentElement?.querySelector('img');
                          var description = anchor.parentElement;
                          return {title: label(anchor), url: anchor.href,
                            poster: image ? (image.currentSrc || image.src || image.getAttribute('data-src') || '') : '',
                            description: description ? (description.innerText || '') : ''};
                        });
                      var next = document.querySelector('a[rel="next"], link[rel="next"], a.next, .pagination a.next');
                      if (!next) next = Array.from(document.querySelectorAll('a[href]')).find(function(anchor) {
                        return (anchor.innerText || '').replace(/\s/g, '').includes(String.fromCharCode(19979,19968,39029));
                      });
                      return JSON.stringify({rows: rows, next: next ? next.href : ''});
                    })()
                """.trimIndent()
                webView.evaluateJavascript(js) { raw ->
                    val decoded = runCatching {
                        val encoded = JSONTokener(raw).nextValue() as? String ?: "[]"
                        JSONObject(encoded)
                    }.getOrDefault(JSONObject())
                    val parsed = decoded.optJSONArray("rows") ?: JSONArray()
                    val query = NetworkCatalog.extractSearchQuery(pageUrl).filterNot(Char::isWhitespace)
                    val videos = (0 until parsed.length()).mapNotNull { i -> parsed.optJSONObject(i)?.toVideo() }
                        .filter { video ->
                            video.siteId == site.id && NetworkCatalog.isOfficialSearchVideoPage(site, video.url) &&
                                (query.isBlank() || video.title.filterNot(Char::isWhitespace).contains(query, ignoreCase = true))
                        }.distinctBy { it.url }
                    if (videos.isNotEmpty()) {
                        cleanup(RenderedPage(videos, decoded.optString("next")))
                    } else if (android.os.SystemClock.uptimeMillis() >= deadline) {
                        android.util.Log.w(
                            "NetworkSearchWebView",
                            "provider=${site.id} timed out; host=${runCatching { URI(webView.url.orEmpty()).host }.getOrNull().orEmpty()} title=${webView.title.orEmpty().take(100)}"
                        )
                        cleanup(RenderedPage(emptyList(), ""))
                    } else handler.postDelayed(poll, 400)
                }
            }
            timeout = Runnable {
                android.util.Log.w(
                    "NetworkSearchWebView",
                    "provider=${site.id} overall timeout; host=${runCatching { URI(webView.url.orEmpty()).host }.getOrNull().orEmpty()} title=${webView.title.orEmpty().take(100)}"
                )
                cleanup(RenderedPage(emptyList(), ""))
            }
            handler.postDelayed(timeout, 25_000L)
            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean =
                    request?.url?.toString()?.let { !NetworkCatalog.isOfficialSitePage(site, it) } ?: false
                override fun onReceivedError(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                    error: android.webkit.WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        android.util.Log.w(
                            "NetworkSearchWebView",
                            "provider=${site.id} main-frame error code=${error?.errorCode} description=${error?.description}"
                        )
                    }
                }
                override fun onReceivedHttpError(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                    response: android.webkit.WebResourceResponse?
                ) {
                    if (request?.isForMainFrame == true) {
                        android.util.Log.w(
                            "NetworkSearchWebView",
                            "provider=${site.id} HTTP ${response?.statusCode}"
                        )
                    }
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    deadline = android.os.SystemClock.uptimeMillis() + 12_000
                    handler.post(poll)
                }
            }
            continuation.invokeOnCancellation {
                handler.post {
                    if (!finished) {
                        finished = true
                        handler.removeCallbacks(poll)
                        handler.removeCallbacks(timeout)
                        webView.stopLoading()
                        container.removeView(webView)
                        webView.destroy()
                    }
                }
            }
            val loadPage = {
                if (!finished) webView.loadUrl(pageUrl)
            }
            val proxyPort = System.getProperty("omni.search.testProxyPort")?.toIntOrNull()
                ?.takeIf { it in 1..65535 }
            val proxyController = ProxyController.getInstance()
            val proxyExecutor = java.util.concurrent.Executor { it.run() }
            if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.PROXY_OVERRIDE)) {
                if (proxyPort != null) {
                    android.util.Log.w("NetworkSearchProxy", "WebView proxy override is unsupported; using system route")
                }
                loadPage()
            } else if (proxyPort == null) {
                // ProxyController state survives Activity recreation. Always clear a
                // previous acceptance proxy before a normal in-app search.
                runCatching {
                    proxyController.clearProxyOverride(
                        proxyExecutor,
                        Runnable { handler.post { loadPage() } }
                    )
                }.onFailure {
                    android.util.Log.w("NetworkSearchProxy", "Could not clear stale WebView proxy", it)
                    handler.post { loadPage() }
                }
            } else {
                runCatching {
                    proxyController.setProxyOverride(
                        ProxyConfig.Builder().addProxyRule("127.0.0.1:$proxyPort").build(),
                        proxyExecutor,
                        Runnable { handler.post { loadPage() } }
                    )
                }.onFailure {
                    handler.post { loadPage() }
                }.onSuccess {
                    android.util.Log.i("NetworkSearchProxy", "Official search WebView uses the acceptance proxy")
                }
            }
        }
    }

    private fun JSONObject.toVideo(): NetworkVideo? {
        val rawUrl = optString("url")
        val url = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
        if (!url.startsWith("https://")) return null
        val title = optString("title").trim().ifBlank { return null }
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        val siteId = when {
            host.endsWith("iqiyi.com") -> "iqiyi"
            host.endsWith("qq.com") -> "tencent"
            host.endsWith("youku.com") -> "youku"
            host.endsWith("bilibili.com") || host.endsWith("b23.tv") -> "bilibili"
            else -> "mango"
        }
        return NetworkVideo("$siteId:${url.substringAfterLast('/').substringBefore('?')}", title, url, optString("poster"), optString("description"), siteId = siteId)
    }
}

/** Search entry point shared by the feature UI and live acceptance tests. */
object NetworkSearchAcceptance {
    suspend fun fetch(activity: Activity, site: NetworkSite, pageUrl: String): List<NetworkVideo> =
        fetchPage(activity, site, pageUrl).videos

    suspend fun fetchPage(activity: Activity, site: NetworkSite, pageUrl: String): NetworkSearchPage {
        val extracted = withContext(Dispatchers.IO) { NetworkCatalog.fetchPage(site, pageUrl) }
        if (extracted.videos.isNotEmpty() || site.id !in NetworkSiteSearchAdapters.providerSiteIds()) return extracted
        val rendered = NetworkOfficialSearchRenderer(activity, site).searchPage(pageUrl)
        return extracted.copy(
            videos = rendered.videos,
            hasNext = rendered.nextPageUrl.isNotBlank(),
            nextPageUrl = rendered.nextPageUrl
        )
    }

    /** Exercises the same official-page WebView renderer even when a native adapter has results. */
    suspend fun fetchOfficialWebView(activity: Activity, site: NetworkSite, pageUrl: String): List<NetworkVideo> =
        NetworkOfficialSearchRenderer(activity, site).search(pageUrl)
}
