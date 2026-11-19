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
    suspend fun search(pageUrl: String): List<NetworkVideo> = withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine { continuation ->
            val container = activity.findViewById<ViewGroup>(android.R.id.content)
            val webView = WebView(activity).apply {
                setBackgroundColor(Color.TRANSPARENT)
                alpha = 0f
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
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
            val layout = FrameLayout.LayoutParams(1, 1)
            container.addView(webView, layout)
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            var finished = false
            var deadline = 0L
            lateinit var poll: Runnable
            lateinit var timeout: Runnable
            fun cleanup(result: List<NetworkVideo>) {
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
                      var isVideoLink = function(anchor) {
                        var title = label(anchor);
                        return /^https:\/\//.test(anchor.href) && /mgtv\.com\/b\/\d+\/\d+/.test(anchor.href) &&
                          title.length > 2 && !/^\d{1,2}:\d{2}$/.test(title);
                      };
                      var cards = Array.from(document.querySelectorAll(
                        '.m-search-video,[class*=search-item],[class*=searchItem],[class*=video-item],[class*=videoItem]'));
                      var rows = cards.map(function(card) {
                        var preferred = card.querySelector('.proright .m-serach-title a') || card.querySelector('.proleft a[href]');
                        var anchor = preferred && isVideoLink(preferred) ? preferred :
                          Array.from(card.querySelectorAll('a[href]')).find(isVideoLink);
                        if (!anchor) return null;
                        var image = card.querySelector('img');
                        var description = card.querySelector('[class*=desc],[class*=intro]');
                        return {title: label(anchor), url: anchor.href,
                          poster: image ? (image.currentSrc || image.src || image.getAttribute('data-src') || '') : '',
                          description: description ? (description.innerText || '') : ''};
                      }).filter(function(row) { return row !== null; });
                      if (!rows.length) {
                        rows = Array.from(document.querySelectorAll('a[href*="/b/"]'))
                          .filter(isVideoLink).map(function(anchor) {
                            var image = anchor.querySelector('img') || anchor.parentElement?.querySelector('img');
                            return {title: label(anchor), url: anchor.href,
                              poster: image ? (image.currentSrc || image.src || image.getAttribute('data-src') || '') : '',
                              description: anchor.parentElement?.innerText || ''};
                          });
                      }
                      return JSON.stringify(rows);
                    })()
                """.trimIndent()
                webView.evaluateJavascript(js) { raw ->
                    val parsed = runCatching {
                        val encoded = JSONTokener(raw).nextValue() as? String ?: "[]"
                        JSONArray(encoded)
                    }.getOrDefault(JSONArray())
                    val query = NetworkCatalog.extractSearchQuery(pageUrl).filterNot(Char::isWhitespace)
                    val videos = (0 until parsed.length()).mapNotNull { i -> parsed.optJSONObject(i)?.toVideo() }
                        .filter { video ->
                            video.siteId == site.id && NetworkCatalog.isOfficialSitePage(site, video.url) &&
                                (query.isBlank() || video.title.filterNot(Char::isWhitespace).contains(query, ignoreCase = true))
                        }
                    if (videos.isNotEmpty()) {
                        cleanup(videos)
                    } else if (android.os.SystemClock.uptimeMillis() >= deadline) cleanup(emptyList())
                    else handler.postDelayed(poll, 400)
                }
            }
            timeout = Runnable { cleanup(emptyList()) }
            handler.postDelayed(timeout, 25_000L)
            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean =
                    request?.url?.toString()?.let { !NetworkCatalog.isOfficialSitePage(site, it) } ?: false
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
            if (proxyPort == null) {
                loadPage()
            } else {
                runCatching {
                    ProxyController.getInstance().setProxyOverride(
                        ProxyConfig.Builder().addProxyRule("127.0.0.1:$proxyPort").build(),
                        java.util.concurrent.Executor { it.run() },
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
    suspend fun fetch(activity: Activity, site: NetworkSite, pageUrl: String): List<NetworkVideo> {
        val extracted = withContext(Dispatchers.IO) { NetworkCatalog.fetch(site, pageUrl) }
        if (extracted.isNotEmpty() || site.id !in NetworkSiteSearchAdapters.providerSiteIds()) return extracted
        return NetworkOfficialSearchRenderer(activity, site).search(pageUrl)
    }
}
