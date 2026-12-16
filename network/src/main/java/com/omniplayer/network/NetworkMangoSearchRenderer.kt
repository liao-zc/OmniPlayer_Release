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

/** Reads the same public result cards users see on an official site page. */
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
            val isHomepage = NetworkCatalog.extractSearchQuery(pageUrl).isBlank()
            var finished = false
            var deadline = 0L
            lateinit var poll: Runnable
            lateinit var timeout: Runnable
            val siteRules = NetworkSiteAdapters.forSite(site.id)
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
                      var providerId = ${org.json.JSONObject.quote(site.id)};
                      var isHomepage = $isHomepage;
                      var cardSelector = ${org.json.JSONObject.quote(siteRules.searchCards)};
                      var titleSelector = ${org.json.JSONObject.quote(siteRules.titleSelectors)};
                      var normalized = function(value) {
                        return (value || '').replace(/<[^>]*>/g, ' ').replace(/\s+/g, '').trim().toLowerCase();
                      };
                      var titleFor = function(anchor, card) {
                        var image = card.querySelector('img') || anchor.querySelector('img');
                        var titleNode = card.querySelector(titleSelector);
                        var candidates = [
                          anchor.getAttribute('data-title'), anchor.getAttribute('data-name'),
                          anchor.getAttribute('aria-label'), anchor.getAttribute('title'),
                          titleNode && titleNode.getAttribute('data-title'),
                          titleNode && titleNode.getAttribute('title'),
                          titleNode && titleNode.innerText,
                          image && image.getAttribute('alt'), anchor.innerText
                        ];
                        return candidates.map(function(value) { return (value || '').trim(); })
                          .find(function(value) {
                            return value.length >= 2 && !/^\d{1,2}:\d{2}$/.test(value);
                          }) || '';
                      };
                      var isVideoLink = function(anchor) {
                        try {
                          var url = new URL(anchor.href);
                          if (url.protocol !== 'https:') return false;
                          var host = url.hostname.toLowerCase();
                          var path = url.pathname;
                          switch (providerId) {
                            case 'youku': return (host === 'youku.com' || host.endsWith('.youku.com')) &&
                              (/\/(v_show|show_page)\//.test(path) || (isHomepage && path === '/video' && !!url.searchParams.get('s')));
                            case 'iqiyi': return (host === 'iqiyi.com' || host.endsWith('.iqiyi.com')) && /\/(a|v|w)_[A-Za-z0-9]+\.html$/.test(path);
                            case 'tencent': return host === 'v.qq.com' && /^\/(x\/(cover|page)|video)\//.test(path);
                            case 'mango': return (host === 'mgtv.com' || host.endsWith('.mgtv.com')) && /\/b\/\d+\/\d+/.test(path);
                            case 'bilibili': return (host === 'bilibili.com' || host.endsWith('.bilibili.com')) &&
                              (/\/video\/BV[0-9A-Za-z]+/.test(path) || /\/bangumi\/play\/(ss|ep)\d+/.test(path));
                            default: return false;
                          }
                        } catch (ignored) { return false; }
                      };
                      var cards = Array.from(document.querySelectorAll(cardSelector));
                      var entries = cards.map(function(card) {
                        return {card: card, anchor: card.matches('a[href]') ? card : card.querySelector('a[href]')};
                      }).filter(function(entry) { return !!entry.anchor; });
                      // Search pages may mix card layouts or lazy-render a second
                      // result group outside the site's primary card selector.
                      // Include those official links too, then deduplicate below.
                      var entryAnchors = new Set(entries.map(function(entry) { return entry.anchor; }));
                      Array.from(document.querySelectorAll('a[href]')).forEach(function(anchor) {
                        if (entryAnchors.has(anchor)) return;
                        entryAnchors.add(anchor);
                        entries.push({
                          card: anchor.closest('article, li, [class*=video-card], [class*=video-item], [class*=result-item]') || anchor,
                          anchor: anchor
                        });
                      });
                      var seen = new Set();
                      var rows = entries.filter(function(entry) {
                        var href = entry.anchor.href;
                        if (!href || seen.has(href)) return false;
                        seen.add(href);
                        return isVideoLink(entry.anchor);
                      }).map(function(entry) {
                        var anchor = entry.anchor;
                        var card = entry.card;
                        var image = card.querySelector('img') || anchor.querySelector('img');
                        var durationNode = card.querySelector('[data-duration], [class*=duration], [class*=video-time], [class*=video_time]');
                        var durationText = durationNode
                          ? (durationNode.getAttribute('data-duration') || durationNode.innerText || durationNode.textContent || '')
                          : '';
                        return {title: titleFor(anchor, card), url: anchor.href,
                          poster: image ? (image.currentSrc || image.src || image.getAttribute('data-src') || '') : '',
                          description: card.innerText || '', durationText: durationText};
                      }).filter(function(row) { return !!row.title; });
                      var next = document.querySelector('a[rel="next"], link[rel="next"], a.next, .pagination a.next, .pages a.next, a[aria-label*="下一页"], a[title*="下一页"]');
                      if (!next) next = Array.from(document.querySelectorAll('a[href]')).find(function(anchor) {
                        return (anchor.innerText || '').replace(/\s/g, '').includes(String.fromCharCode(19979,19968,39029));
                      });
                      var anchors = Array.from(document.querySelectorAll('a[href]'));
                      var officialVideoLinks = anchors.filter(function(anchor) {
                        return isVideoLink(anchor);
                      });
                      var searchTerm = ${org.json.JSONObject.quote(NetworkCatalog.extractSearchQuery(pageUrl))};
                      var queryTextMatches = officialVideoLinks.filter(function(anchor) {
                        return normalized(titleFor(anchor, anchor.closest(cardSelector) || anchor))
                          .includes(normalized(searchTerm));
                      }).length;
                      return JSON.stringify({rows: rows, next: next ? next.href : '', diagnostic: {
                        readyState: document.readyState,
                        anchorCount: anchors.length,
                        officialVideoLinkCount: officialVideoLinks.length,
                        queryTitleMatchCount: queryTextMatches,
                        bodyContainsQuery: !!searchTerm && normalized(document.body && document.body.innerText).includes(normalized(searchTerm)),
                        mgtvResourceCount: performance.getEntriesByType('resource').filter(function(entry) {
                          try { return new URL(entry.name).hostname.endsWith('mgtv.com'); } catch (ignored) { return false; }
                        }).length
                      }});
                    })()
                """.trimIndent()
                webView.evaluateJavascript(js) { raw ->
                    val decoded = runCatching {
                        val encoded = JSONTokener(raw).nextValue() as? String ?: "[]"
                        JSONObject(encoded)
                    }.getOrDefault(JSONObject())
                    val parsed = decoded.optJSONArray("rows") ?: JSONArray()
                    val rows = (0 until parsed.length()).mapNotNull { i -> parsed.optJSONObject(i)?.toVideo() }
                    val query = NetworkCatalog.extractSearchQuery(pageUrl)
                    val homepageRows = if (isHomepage && site.id == "youku") {
                        rows.mapNotNull(NetworkSearchStrategy_Youku::normalizeHomepageRecommendation)
                    } else {
                        rows
                    }
                    val videos = if (isHomepage) {
                        filterOfficialHomepageRecommendations(site, homepageRows)
                    } else {
                        filterRelevantOfficialSearchResults(site, query, rows)
                    }
                    if (videos.isNotEmpty()) {
                        cleanup(RenderedPage(videos, decoded.optString("next")))
                    } else if (android.os.SystemClock.uptimeMillis() >= deadline) {
                        val diagnostic = decoded.optJSONObject("diagnostic") ?: JSONObject()
                        android.util.Log.w(
                            "NetworkSearchWebView",
                            "provider=${site.id} timed out; host=${runCatching { URI(webView.url.orEmpty()).host }.getOrNull().orEmpty()} " +
                                "title=${webView.title.orEmpty().take(100)} ready=${diagnostic.optString("readyState")} " +
                                "anchors=${diagnostic.optInt("anchorCount")} officialLinks=${diagnostic.optInt("officialVideoLinkCount")} " +
                                "queryTitleMatches=${diagnostic.optInt("queryTitleMatchCount")} " +
                                "bodyContainsQuery=${diagnostic.optBoolean("bodyContainsQuery")} " +
                                "mgtvResources=${diagnostic.optInt("mgtvResourceCount")}"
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
        val title = cleanOfficialSearchTitle(optString("title")).ifBlank { return null }
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        val siteId = when {
            host.endsWith("iqiyi.com") -> "iqiyi"
            host.endsWith("qq.com") -> "tencent"
            host.endsWith("youku.com") -> "youku"
            host.endsWith("bilibili.com") || host.endsWith("b23.tv") -> "bilibili"
            else -> "mango"
        }
        val description = optString("description")
        val episodeCount = NetworkOfficialSearchPolicy.parseEpisodeCount(description)
        return NetworkVideo(
            id = "$siteId:${NetworkCatalog.stableSearchIdentity(url)}",
            title = title,
            url = url,
            poster = optString("poster"),
            description = description,
            episodeCount = episodeCount,
            durationSeconds = NetworkOfficialSearchPolicy.parseDurationSeconds(optString("durationText")),
            isOfficialCollection = episodeCount > 1,
            siteId = siteId,
            searchSiteId = site.id
        )
    }
}

internal fun cleanOfficialSearchTitle(value: String): String =
    org.jsoup.Jsoup.parse(value).text().replace(Regex("\\s+"), " ").trim()

internal fun filterRelevantOfficialSearchResults(
    site: NetworkSite,
    query: String,
    videos: List<NetworkVideo>
): List<NetworkVideo> {
    if (query.isBlank()) return emptyList()
    return videos.map { video ->
        video.copy(
            title = cleanOfficialSearchTitle(video.title),
            searchSiteId = video.searchSiteId.ifBlank { site.id }
        )
    }
        .filter { video ->
            val playbackSite = NetworkSites.defaults.firstOrNull { it.id == video.siteId }
            playbackSite != null && video.searchSiteId == site.id &&
                video.siteId in NetworkSiteSearchAdapters.providerSiteIds() &&
                NetworkCatalog.isOfficialSearchVideoPage(playbackSite, video.url) &&
                !NetworkOfficialSearchPolicy.isMetadataOnlyTitle(video.title)
        }.distinctBy { it.url }
}

internal fun filterOfficialHomepageRecommendations(
    site: NetworkSite,
    videos: List<NetworkVideo>
): List<NetworkVideo> = videos
    .map { video -> video.copy(title = cleanOfficialSearchTitle(video.title)) }
    .filter { video ->
        val title = video.title.trim()
        val isAdvertisement = title.matches(Regex("^(?:ad|advertisement|广告)(?:[:：\\s].*)?$", RegexOption.IGNORE_CASE))
        val isSiteNavigation = title == site.name || Regex("(?:官方网站|官网|首页)$").containsMatchIn(title)
        video.siteId == site.id && !isAdvertisement && !isSiteNavigation &&
            NetworkCatalog.isOfficialSearchVideoPage(site, video.url)
    }
    .distinctBy { it.url }
    .take(120)

data class NetworkSearchPageEvidence(
    val page: NetworkSearchPage,
    val officialPageResults: List<NetworkVideo>,
    val officialPageAvailable: Boolean
)

/** Search entry point shared by the feature UI and live acceptance tests. */
object NetworkSearchAcceptance {
    suspend fun fetch(activity: Activity, site: NetworkSite, pageUrl: String): List<NetworkVideo> =
        fetchPage(activity, site, pageUrl).videos

    suspend fun fetchPage(activity: Activity, site: NetworkSite, pageUrl: String): NetworkSearchPage =
        fetchPageWithEvidence(activity, site, pageUrl).page

    suspend fun fetchPageWithEvidence(activity: Activity, site: NetworkSite, pageUrl: String): NetworkSearchPageEvidence {
        val nativePage = withContext(Dispatchers.IO) { NetworkCatalog.fetchPage(site, pageUrl) }
            .let { page -> page.copy(videos = NetworkSiteSearchAdapters.mergeSearchSeriesResults(page.videos)) }
        val isHomepage = NetworkCatalog.extractSearchQuery(pageUrl).isBlank()
        val nativeVideos = if (isHomepage && site.id in NetworkSiteSearchAdapters.providerSiteIds()) {
            filterOfficialHomepageRecommendations(site, nativePage.videos)
        } else {
            nativePage.videos
        }
        if (site.id !in NetworkSiteSearchAdapters.providerSiteIds()) {
            return NetworkSearchPageEvidence(nativePage, emptyList(), false)
        }
        val rendered = runCatching { NetworkOfficialSearchRenderer(activity, site).searchPage(pageUrl) }.getOrNull()
        if (isHomepage) {
            val recommendations = when {
                site.id == "iqiyi" && nativeVideos.isNotEmpty() ->
                    (nativeVideos + rendered?.videos.orEmpty())
                        .distinctBy { NetworkCatalog.stableSearchIdentity(it.url) }
                rendered?.videos?.isNotEmpty() == true -> rendered?.videos.orEmpty()
                else -> nativeVideos
            }
            val page = nativePage.copy(
                videos = recommendations.distinctBy { "${it.siteId.lowercase()}|${it.id}|${it.url}" },
                hasNext = rendered?.nextPageUrl?.isNotBlank() == true || nativePage.hasNext,
                nextPageUrl = rendered?.nextPageUrl?.takeIf(String::isNotBlank) ?: nativePage.nextPageUrl
            )
            val officialResults = rendered?.videos.orEmpty()
            return NetworkSearchPageEvidence(page, officialResults, officialResults.isNotEmpty())
        }
        val officialResults = NetworkOfficialSearchPolicy.selectResults(site, nativeVideos, rendered?.videos.orEmpty())
        val page = nativePage.copy(
            videos = officialResults,
            hasNext = rendered?.nextPageUrl?.isNotBlank() == true || nativePage.hasNext,
            nextPageUrl = rendered?.nextPageUrl?.takeIf(String::isNotBlank) ?: nativePage.nextPageUrl
        )
        val renderedResults = rendered?.videos.orEmpty()
        return NetworkSearchPageEvidence(page, renderedResults, renderedResults.isNotEmpty())
    }

    /** Exercises the same official-page WebView renderer even when a native adapter has results. */
    suspend fun fetchOfficialWebView(activity: Activity, site: NetworkSite, pageUrl: String): List<NetworkVideo> =
        NetworkOfficialSearchRenderer(activity, site).search(pageUrl)
}
