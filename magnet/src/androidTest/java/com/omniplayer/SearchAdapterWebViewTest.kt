package com.omniplayer

import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.SearchProvider
import com.omniplayer.magnet.SearchProviderCatalog
import com.omniplayer.magnet.SearchProviderProfile
import com.omniplayer.magnet.search.MagnetSearchWebController
import com.omniplayer.magnet.search.SearchWebResourceFallback
import com.omniplayer.magnet.isUsefulMagnetResultTitle
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SearchAdapterWebViewTest {
    private data class Expected(
        val title: String,
        val size: String?,
        val heat: String? = null,
        val publishedAt: String? = null,
        val format: String? = null
    )
    private data class Fixture(
        val provider: String,
        val baseUrl: String,
        val searchHtml: String,
        val detailHtml: String,
        val expected: List<Expected>,
        val expectedNextPage: String? = null,
        val expectedNativeClick: Boolean = false,
        val expectedScanComplete: Boolean = false,
        val expectedTotalPages: Int? = null,
        val query: String = "蜘蛛侠",
        val expectedSourceMatched: Boolean? = null
    )

    @Test fun blockedJqueryCdnUsesBundledSearchPageCompatibilityLibrary() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val finished = CountDownLatch(1)
        val value = java.util.concurrent.atomic.AtomicReference<String>()
        val web = arrayOfNulls<WebView>(1)
        val html = """<html><body><script src="https://cdn.example/jquery/1.12.4/jquery.min.js"></script>
            <script>$('body').attr('data-jquery', 'ready');</script></body></html>"""
        instrumentation.runOnMainSync {
            WebView(context).also { view ->
                web[0] = view
                view.settings.javaScriptEnabled = true
                view.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: android.webkit.WebResourceRequest?): android.webkit.WebResourceResponse? =
                        SearchWebResourceFallback.intercept(context, request)
                            ?: super.shouldInterceptRequest(view, request)

                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript("document.body.getAttribute('data-jquery')") {
                            if (it == "\"ready\"") {
                                value.set(it)
                                finished.countDown()
                            }
                        }
                    }
                }
                view.loadDataWithBaseURL("https://search.example/", html, "text/html", "UTF-8", null)
            }
        }
        try {
            assertTrue("bundled jQuery did not run after external CDN interception", finished.await(5, TimeUnit.SECONDS))
            assertEquals("\"ready\"", value.get())
        } finally {
            instrumentation.runOnMainSync { web[0]?.apply { stopLoading(); destroy() } }
        }
    }

    @Test fun featureSearchControllerSubmitsQueryThroughGenericSearchForm() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val submitted = CountDownLatch(1)
        val value = java.util.concurrent.atomic.AtomicReference<String>()
        val web = arrayOfNulls<WebView>(1)
        val controller = MagnetSearchWebController(context)
        val bridge = object {
            @JavascriptInterface fun onSearchSubmitted(pageUrl: String) {
                instrumentation.runOnMainSync {
                    web[0]?.evaluateJavascript("document.querySelector('input[type=search]').value") {
                        value.set(it)
                        submitted.countDown()
                    }
                }
            }
        }
        val html = """<html><meta charset="utf-8"><body>
            <form onsubmit="event.preventDefault(); window.didSubmit=true; return false">
              <input type="search" name="q"><button type="submit">Search</button>
            </form></body></html>"""
        instrumentation.runOnMainSync {
            WebView(context).also { view ->
                web[0] = view
                view.settings.javaScriptEnabled = true
                view.addJavascriptInterface(bridge, "FreeMagnetResults")
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        controller.submitQuery(view, "family film", null) {}
                    }
                }
                view.loadDataWithBaseURL("https://search.example/", html, "text/html", "UTF-8", null)
            }
        }
        try {
            assertTrue("feature controller did not submit a generic search form", submitted.await(4, TimeUnit.SECONDS))
            assertEquals("\"family film\"", value.get())
        } finally {
            instrumentation.runOnMainSync {
                web[0]?.apply { stopLoading(); removeJavascriptInterface("FreeMagnetResults"); destroy() }
            }
        }
    }

    @Test fun catalogProfilesMatchConfiguredWildcardHosts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val profile = SearchProviderCatalog.load(context).definitions
            .asSequence().map { it.profile }
            .first { candidate -> candidate.hosts.any { '*' in it } }
        val pattern = profile.hosts.first { '*' in it }
        val matchingHost = pattern.replace("*", "probe")
        assertTrue("configured wildcard did not match $matchingHost", profile.matchesHost(matchingHost))
        assertFalse("wildcard profile matched an unrelated host", profile.matchesHost("unrelated.invalid"))
    }

    @Test fun genericScannerDismissesMarkedAdOverlayAndKeepsPlayerUi() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val pageInfo = CountDownLatch(1)
        val checked = CountDownLatch(1)
        val checkResult = java.util.concurrent.atomic.AtomicReference<String>()
        val web = arrayOfNulls<WebView>(1)
        val bridge = object {
            @JavascriptInterface fun onResultsFrom(pageUrl: String, json: String) = Unit
            @JavascriptInterface fun onPageInfoFrom(pageUrl: String, json: String) { pageInfo.countDown() }
        }
        val script = context.assets.open("magnet-search.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__QUERY_JSON__", JSONObject.quote("demo"))
            .replace("__PROFILE_JSON__", scannerProfile(context, "https://custom.example/").toScannerJson().toString())
            .replace("__SESSION_JSON__", "1")
        val html = """<html><meta charset="utf-8"><body>
            <div id="ad-layer" class="advertisement-popup" style="position:fixed;z-index:9999">
              <button onclick="this.parentElement.remove()">Close</button><span>Sponsored message</span>
            </div>
            <div id="player-surface" class="player-surface" style="position:fixed;z-index:9000">Video controls</div>
            <div id="confirm-dialog" role="dialog"><button>Close</button><span>Confirm download</span></div>
            </body></html>"""
        instrumentation.runOnMainSync {
            WebView(context).also { view ->
                web[0] = view
                view.settings.javaScriptEnabled = true
                view.addJavascriptInterface(bridge, "FreeMagnetResults")
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) { view.evaluateJavascript(script, null) }
                }
                view.loadDataWithBaseURL("https://custom.example/", html, "text/html", "UTF-8", null)
            }
        }
        try {
            assertTrue("scanner did not inspect the fixture", pageInfo.await(3, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                web[0]?.evaluateJavascript(
                    "document.getElementById('ad-layer')===null && !!document.getElementById('player-surface') && !!document.getElementById('confirm-dialog')"
                ) { value -> checkResult.set(value); checked.countDown() }
            }
            assertTrue("overlay check timed out", checked.await(3, TimeUnit.SECONDS))
            assertEquals("true", checkResult.get())
        } finally {
            instrumentation.runOnMainSync {
                web[0]?.apply {
                    evaluateJavascript("window.__fmpStopped=true", null)
                    stopLoading()
                    removeJavascriptInterface("FreeMagnetResults")
                    destroy()
                }
            }
        }
    }

    @Test fun genericScannerClicksOnlyExplicitVerificationContinueControl() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val completed = CountDownLatch(1)
        val magnetReceived = CountDownLatch(1)
        val prematureCompletion = java.util.concurrent.atomic.AtomicBoolean(false)
        val web = arrayOfNulls<WebView>(1)
        val bridge = object {
            @JavascriptInterface fun onResultsFrom(pageUrl: String, json: String) { magnetReceived.countDown() }
            @JavascriptInterface fun onPageInfoFrom(pageUrl: String, json: String) {
                if (JSONObject(json).optBoolean("complete")) {
                    if (magnetReceived.count == 1L) prematureCompletion.set(true)
                    completed.countDown()
                }
            }
        }
        val script = context.assets.open("magnet-search.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__QUERY_JSON__", JSONObject.quote("demo"))
            .replace("__PROFILE_JSON__", SearchProviderProfile(SearchProvider("Custom", "https://custom.example/")).toScannerJson().toString())
            .replace("__SESSION_JSON__", "1")
        val html = """<html><meta charset="utf-8"><body><h1>&#x9a8c;&#x8bc1;&#x9875;&#x9762;</h1><p>&#x8bf7;&#x70b9;&#x51fb;&#x4e0b;&#x9762;&#x6309;&#x94ae;&#x4ee5;&#x7ee7;&#x7eed;&#x8bbf;&#x95ee;</p>
            <a class="challenge-c" href="javascript:void(0)">click/&#x70b9;&#x51fb;&#x8bbf;&#x95ee;</a>
            <button onclick="window.__ordinaryClicks=(window.__ordinaryClicks||0)+1">Click here</button>
            <script>
              window.__verificationClicks=0;window.__ordinaryClicks=0;
              document.querySelector('.challenge-c').addEventListener('click',function(){
                window.__verificationClicks++;
                document.body.innerHTML='<h2>demo result</h2><a href="magnet:?xt=urn:btih:dddddddddddddddddddddddddddddddddddddddd">magnet</a>';
              });
            </script></body></html>"""
        instrumentation.runOnMainSync {
            WebView(context).also { view ->
                web[0] = view
                view.settings.javaScriptEnabled = true
                view.addJavascriptInterface(bridge, "FreeMagnetResults")
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) { view.evaluateJavascript(script, null) }
                }
                view.loadDataWithBaseURL("https://custom.example/", html, "text/html", "UTF-8", null)
            }
        }
        try {
            assertTrue("scanner did not inspect verification fixture", completed.await(3, TimeUnit.SECONDS))
            assertTrue("generic challenge continue click did not reveal the result page", magnetReceived.await(3, TimeUnit.SECONDS))
            assertFalse("scanner marked search complete before the verification click settled", prematureCompletion.get())
            val checked = CountDownLatch(1)
            val result = java.util.concurrent.atomic.AtomicReference<String>()
            instrumentation.runOnMainSync {
                web[0]?.evaluateJavascript("JSON.stringify([window.__verificationClicks,window.__ordinaryClicks])") { value ->
                    result.set(value)
                    checked.countDown()
                }
            }
            assertTrue("verification click check timed out", checked.await(3, TimeUnit.SECONDS))
            val values = JSONObject("{\"value\":${result.get()}}").getString("value")
            assertEquals("[1,0]", values)
        } finally {
            instrumentation.runOnMainSync {
                web[0]?.apply {
                    evaluateJavascript("window.__fmpStopped=true", null)
                    stopLoading()
                    removeJavascriptInterface("FreeMagnetResults")
                    destroy()
                }
            }
        }
    }

    @Test fun genericDetailScanFollowsConfirmationAndKeepsUnmatchedFilenameAndMetadata() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val received = CountDownLatch(1)
        val web = arrayOfNulls<WebView>(1)
        val result = java.util.concurrent.atomic.AtomicReference<JSONObject>()
        val bridge = object {
            @JavascriptInterface fun onResultsFrom(pageUrl: String, json: String) {
                result.set(JSONArray(json).optJSONObject(0))
                received.countDown()
            }
            @JavascriptInterface fun onPageInfoFrom(pageUrl: String, json: String) = Unit
        }
        val scanner = context.assets.open("magnet-search.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__QUERY_JSON__", JSONObject.quote("SW 中文"))
            .replace("__PROFILE_JSON__", SearchProviderProfile(SearchProvider("Custom", "https://custom.example/")).toScannerJson().toString())
            .replace("__SESSION_JSON__", "1")
        val confirmation = """<html><body><h2>Verification</h2><p>Please click the button below to continue to the site</p><form action="/continue"><button name="continue" value="1">Continue</button></form></body></html>"""
        val detail = """<html><body><h1>Completely.Unmatched.Movie.2024.mkv</h1><p>File size: 2.22 GB</p><p>Created time: 2018-05-06</p><p>Hit count: 901</p><textarea>magnet:?xt=urn:btih:2020202020202020202020202020202020202020</textarea></body></html>"""
        val fetchStub = """window.fetch=function(url){var value=String(url);var body=value.indexOf('/continue')>=0?${JSONObject.quote(detail)}:${JSONObject.quote(confirmation)};return Promise.resolve({ok:true,text:function(){return Promise.resolve(body)}})};"""
        val page = """<html><body><article><a href="https://custom.example/item">Completely unmatched result</a></article></body></html>"""
        instrumentation.runOnMainSync {
            WebView(context).also { view ->
                web[0] = view
                view.settings.javaScriptEnabled = true
                view.addJavascriptInterface(bridge, "FreeMagnetResults")
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) { view.evaluateJavascript(fetchStub + scanner, null) }
                }
                view.loadDataWithBaseURL("https://custom.example/search?q=SW", page, "text/html", "UTF-8", null)
            }
        }
        try {
            assertTrue("detail page after generic confirmation was not scanned", received.await(8, TimeUnit.SECONDS))
            val row = result.get()
            assertEquals("Completely.Unmatched.Movie.2024.mkv", row.optString("title"))
            assertEquals("2.22GB", row.optString("sizeText"))
            assertEquals("901", row.optString("heat"))
            assertEquals("2018-05-06", row.optString("publishedAt"))
            assertEquals(".MKV", row.optString("format"))
            assertFalse("query mismatch must not discard a source result", row.optBoolean("sourceMatched"))
        } finally {
            instrumentation.runOnMainSync {
                web[0]?.apply {
                    evaluateJavascript("window.__fmpStopped=true", null)
                    stopLoading()
                    removeJavascriptInterface("FreeMagnetResults")
                    destroy()
                }
            }
        }
    }

    @Test fun allConfiguredEnginesExtractPerMagnetFilenameAndSize() {
        val fixtures = listOf(
            Fixture(
                "Custom", "https://custom.example/search?q=demo",
                """<main><section><h2>Independent.Movie.2024.1080p.mkv</h2><p>Size: 1.25 GB</p><a href="magnet:?xt=urn:btih:dddddddddddddddddddddddddddddddddddddddd">Magnet</a></section></main>""",
                "", listOf(Expected("Independent.Movie.2024.1080p.mkv", "1.25GB"))
            ),
            Fixture(
                "Custom", "https://custom.example/search?q=year",
                """<section class="result-card"><h2>2024</h2><span>Size: 1 GB</span><a href="magnet:?xt=urn:btih:1212121212121212121212121212121212121212">Magnet</a></section>""",
                "", listOf(Expected("未提供文件名 - 12121212", "1GB"))
            ),
            Fixture(
                "Custom", "https://custom.example/search?q=SW%20%E4%B8%AD%E6%96%87",
                """<div>Total 5 pages</div><nav class="pagination"><a class="current" href="?page=1">1</a><a rel="next" href="?page=2">Next</a></nav><article class="result"><a href="https://custom.example/item">SW 中文 release</a></article>""",
                """<h2>SW 中文 release.2024.mkv</h2><span>Size: 1.2 GB</span><a href="magnet:?xt=urn:btih:1313131313131313131313131313131313131313">Magnet</a>""",
                listOf(Expected("SW 中文 release.2024.mkv", "1.2GB")), expectedNextPage = "page=2", expectedTotalPages = 5
            ),
            Fixture(
                "Custom", "https://custom.example/search?q=SW%20%E4%B8%AD%E6%96%87",
                """<div class="result-card"><div>添加时间：9 643 · 格式待解析</div><div>999.27MB · 格式 — · 2013-05-30 · 9 个文件 · 热度 643</div><a href="magnet:?xt=urn:btih:d41064661c8e07f955ba49b8bc969c5ce12f3b32">磁力链接</a></div>""",
                "", listOf(Expected("未提供文件名 - d4106466", "999.27MB"))
            ),
            Fixture(
                "Custom", "https://custom.example/search?q=demo",
                """<div class="result-card"><div>&#x94fe;&#x63a5;&#x64cd;&#x4f5c;: &#x6253;&#x5f00;&#x94fe;&#x63a5; &#x5728;&#x7ebf; &#x94fe;&#x63a5; &#x6536;&#x5f55;&#x65f6;&#x95f4;: 2026-10-20</div><div>DMCA: &#x8fdd;&#x89c4;&#x4e3e;&#x62a5; &#x6587;&#x4ef6;&#x5217;&#x8868; · &#x683c;&#x5f0f;&#x5f85;&#x89e3;&#x6790</div><div>3.6 GB · format — · 2026-10-20 · file count — · heat —</div><a href="magnet:?xt=urn:btih:d41064661c8e07f955ba49b8bc969c5ce12f3b32">Magnet</a></div>""",
                "", listOf(Expected("\u672a\u63d0\u4f9b\u6587\u4ef6\u540d - d4106466", "3.6GB"))
            ),
            Fixture(
                "Custom", "https://custom.example/search?q=demo",
                """<table><tr><td><a href="http://custom.example/!result">Ubuntu desktop image</a></td></tr></table>""",
                """<h2>Ubuntu-24.04-desktop-amd64.iso</h2><p>Size: 3.7 GB</p><input value="magnet:?xt=urn:btih:eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee">""",
                listOf(Expected("Ubuntu-24.04-desktop-amd64.iso", "3.7GB"))
            ),
            Fixture(
                "Custom", "https://custom.example/search?q=SW%20%E4%B8%AD%E6%96%87",
                """<article class="result"><a href="https://custom.example/item">SW-303 &#x4e2d;&#x6587; subtitle</a></article>""",
                """<h2>SW-303 &#x4e2d;&#x6587; subtitle.mkv</h2><span>Size: 1 GB</span><a href="magnet:?xt=urn:btih:1414141414141414141414141414141414141414">Magnet</a>""",
                listOf(Expected("SW-303 \u4e2d\u6587 subtitle.mkv", "1GB")), query = "SW \u4e2d\u6587", expectedSourceMatched = true
            ),
            Fixture(
                "Generic metadata", "https://custom.example/search?q=SW%20%E4%B8%AD%E6%96%87",
                """<article><h3>Other.Movie.2024.mkv</h3><span>文件大小：1.01 GB</span><span>创建时间：2018-05-02</span><span>访问次数：329</span><a href="magnet:?xt=urn:btih:1919191919191919191919191919191919191919">磁力链接</a></article>""",
                "", listOf(Expected("Other.Movie.2024.mkv", "1.01GB", "329", "2018-05-02", ".MKV")),
                query = "SW 中文"
            ),
            Fixture(
                "Generic detail metadata merge", "https://custom.example/search?q=SW%20%E4%B8%AD%E6%96%87",
                """<article class="result"><a href="https://custom.example/item">SW-301 中文结果</a><span>文件大小：2.22 GB</span><span>创建时间：2018-05-06</span><span>下载热度：901</span><span>文件格式：.mkv</span></article>""",
                """<h1>SW-301 中文结果</h1><textarea>magnet:?xt=urn:btih:2121212121212121212121212121212121212121</textarea>""",
                listOf(Expected("SW-301 中文结果", "2.22GB", "901", "2018-05-06", ".MKV")),
                query = "SW 中文"
            ),
            Fixture(
                "Generic nested metric metadata", "https://custom.example/search?q=SW%20%E4%B8%AD%E6%96%87",
                """<article class="result"><div class="identity"><a href="https://custom.example/item"><span>SW-130 subtitle</span></a></div><div class="resource-size">文件大小：1.47 GB</div><div class="resource-heat"><span>928</span></div><div class="resource-format">文件格式：AVI</div><time datetime="2017-09-14"></time></article>""",
                """<h1>SW-130 subtitle</h1><textarea>magnet:?xt=urn:btih:2222222222222222222222222222222222222222</textarea>""",
                listOf(Expected("SW-130 subtitle", "1.47GB", "928", "2017-09-14", ".AVI")),
                query = "SW 中文", expectedScanComplete = true
            ),
            Fixture(
                "Generic sample filename inheritance", "https://custom.example/search?q=SW%20%E4%B8%AD%E6%96%87",
                """<li><a href="https://custom.example/item"><b>SW</b>-247(中文字幕)<p class="sample">SW-247R.mp4</p></a><span>1.03 GB</span></li>""",
                """<h1>SW-247(中文字幕)</h1><textarea>magnet:?xt=urn:btih:2323232323232323232323232323232323232323</textarea>""",
                listOf(Expected("SW-247R.mp4", "1.03GB", null, null, ".MP4")),
                query = "SW 中文", expectedScanComplete = true
            ),
            Fixture(
                "Generic noisy results", "https://custom.example/search?q=SW%20%E4%B8%AD%E6%96%87",
                """<div class="result-card"><h3>链接已被屏蔽</h3><span>Size: 1 GB</span><a href="magnet:?xt=urn:btih:1515151515151515151515151515151515151515">复制链接</a></div><div class="result-card"><h3>ØMagnet</h3><span>Size: 2 GB</span><a href="magnet:?xt=urn:btih:1616161616161616161616161616161616161616">Magnet</a></div><div class="result-card"><h3>SW-130 中文字幕.mkv</h3><span>Size: 3 GB</span><a href="magnet:?xt=urn:btih:1717171717171717171717171717171717171717">Magnet</a></div>""",
                "", listOf(Expected("未提供文件名 - 15151515", null), Expected("未提供文件名 - 16161616", null), Expected("SW-130 中文字幕.mkv", "3GB")), query = "SW 中文"
            ),
            Fixture(
                "mg.dobt.cc", "https://mg.dobt.cc/search?wd=%E4%B8%AD%E6%96%87%E5%AD%97%E5%B9%95",
                """<div class="fenye"><a class="current" href="?wd=x&page=1">1</a><a rel="next" href="?wd=x&page=2">Next</a></div><div class="result-card"><div class="file-title">[视频] 中文字幕 Spider.Man.2002.1080p.mkv</div><div>大小：1.80GB · 文件数：4</div><a title="[]" href="magnet:?xt=urn:btih:1111111111111111111111111111111111111111">磁力链接</a></div><div class="result-card"><a class="action" title="[]" href="magnet:?xt=urn:btih:8888888888888888888888888888888888888888">磁力链接</a><span>文件名：中文字幕.第二集.1080p.mkv</span><span>大小：1.20GB</span></div>""",
                "", listOf(Expected("[视频] 中文字幕 Spider.Man.2002.1080p.mkv", "1.80GB"), Expected("中文字幕.第二集.1080p.mkv", "1.20GB")), expectedNextPage = "page=2"
            ),
            Fixture(
                "clg.im", "https://clg.im/search?q=demo",
                """<div class="pagebar"><a class="current" href="?q=demo&page=1">1</a><a href="?q=demo&page=2">2</a><a class="next" href="?q=demo&page=2">下一页</a></div><div class="result"><h3 class="file-title">Nezha.2025.1080p.mkv</h3><span>大小：2.3GB</span><a href="magnet:?xt=urn:btih:9999999999999999999999999999999999999999">磁力链接</a></div>""",
                "", listOf(Expected("Nezha.2025.1080p.mkv", "2.3GB")), expectedNextPage = "page=2"
            ),
            Fixture(
                "clg.im", "https://clg.im/search?q=demo",
                """<div class="pagebar"><a class="current" href="?q=demo&page=1">1</a><a class="next" href="javascript:void(0)" onclick="window.__sourcePageClicked=2;return false">下一页</a></div><div class="result"><h3 class="file-title">Example.Movie.2026.1080p.mkv</h3><span>大小：1.4GB</span><a href="magnet:?xt=urn:btih:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb">磁力链接</a></div>""",
                "", listOf(Expected("Example.Movie.2026.1080p.mkv", "1.4GB")), expectedNativeClick = true
            ),
            Fixture(
                "ciliduo.org", "https://ar.dobt.cc/search?wd=demo",
                """<iframe src="https://example.com/banner"></iframe><div class="result-card"><h3 class="file-title">CiliDuo.Movie.2026.mkv</h3><span>大小：1.4GB</span><a href="magnet:?xt=urn:btih:cccccccccccccccccccccccccccccccccccccccc">磁力链接</a></div>""",
                "", listOf(Expected("CiliDuo.Movie.2026.mkv", "1.4GB")), expectedScanComplete = true
            ),
            Fixture(
                "ciliduo.de", "https://ciliduo.de/search?wd=demo",
                """<div class="pagination"><a class="active" href="?wd=demo&page=1">1</a><a href="?wd=demo&page=2">2</a><a rel="next" href="?wd=demo&page=2">下一页</a></div><div class="result-card"><h3 class="file-title">Example.Movie.2026.1080p.mkv</h3><span>大小：1.4GB</span><a href="magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa">磁力链接</a></div>""",
                "", listOf(Expected("Example.Movie.2026.1080p.mkv", "1.4GB")), expectedNextPage = "page=2"
            ),
        )
        fixtures.forEach { fixture ->
            val rows = scan(fixture)
            assertEquals("${fixture.provider} magnet count", fixture.expected.size, rows.size)
            fixture.expected.forEach { expected ->
                val actual = rows.firstOrNull { it.optString("title") == expected.title }
                assertTrue("${fixture.provider} missing filename ${expected.title}; rows=$rows", actual != null)
                expected.size?.let { size ->
                    assertEquals("${fixture.provider} size for ${expected.title}; row=$actual", size, actual!!.optString("sizeText"))
                    assertTrue("${fixture.provider} parsed size bytes", actual.optLong("bytes") > 0L)
                }
                expected.heat?.let { value -> assertEquals("${fixture.provider} heat for ${expected.title}", value, actual!!.optString("heat")) }
                expected.publishedAt?.let { value -> assertEquals("${fixture.provider} date for ${expected.title}", value, actual!!.optString("publishedAt")) }
                expected.format?.let { value -> assertEquals("${fixture.provider} format for ${expected.title}", value, actual!!.optString("format")) }
            }
            fixture.expectedSourceMatched?.let { expected ->
                assertEquals("${fixture.provider} query tokens must match across title separators", expected, rows.firstOrNull()?.optBoolean("sourceMatched"))
            }
            if (fixture.provider == "Generic noisy results") {
                val relevant = rows.single { it.optString("title") == "SW-130 中文字幕.mkv" }
                assertTrue("real SW Chinese subtitle result must match query", relevant.optBoolean("sourceMatched"))
                assertTrue("generic page labels must not match the query", rows.filterNot { it === relevant }.none { it.optBoolean("sourceMatched") })
            }
            assertTrue("${fixture.provider} must not use article headline as file name", rows.none { it.optString("title").contains("那篇文章标题") || it.optString("title") == "蜘蛛侠相关资源" })
        }
        assertTrue("bare numeric metadata is not a useful resource title", !isUsefulMagnetResultTitle("2024"))
        assertTrue("numeric filename with extension remains a useful title", isUsefulMagnetResultTitle("2024.mkv"))
        assertFalse("generic ØMagnet label is not a filename", isUsefulMagnetResultTitle("ØMagnet"))
        assertFalse("ØMagnet does not match a user query", com.omniplayer.magnet.isRelevantSearchTitle("SW 中文", "ØMagnet"))
    }

    @Test fun scannerUsesCurrentQueryAndSessionWhenSearchRepeatsWithoutNavigation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val received = CountDownLatch(1)
        val repeatedReceived = CountDownLatch(1)
        val resultCount = java.util.concurrent.atomic.AtomicInteger()
        val title = java.util.concurrent.atomic.AtomicReference("")
        val pageInfo = java.util.concurrent.atomic.AtomicReference("")
        val web = arrayOfNulls<WebView>(1)
        val bridge = object {
            @JavascriptInterface fun onResultsFrom(pageUrl: String, json: String) {
                val row = JSONArray(json).optJSONObject(0) ?: return
                title.set(row.optString("title"))
                if (resultCount.incrementAndGet() >= 2) repeatedReceived.countDown()
                received.countDown()
            }
            @JavascriptInterface fun onPageInfoFrom(pageUrl: String, json: String) { pageInfo.set(json) }
        }
        val provider = SearchProvider("Custom", "https://custom.example/")
        val profile = SearchProviderProfile(
            provider = provider,
            detailLinkSelectors = listOf("a.detail"),
            detailLinksMustMatchQuery = true
        ).toScannerJson().toString()
        val initialScript = context.assets.open("magnet-search.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__QUERY_JSON__", JSONObject.quote("old query"))
            .replace("__PROFILE_JSON__", profile)
            .replace("__SESSION_JSON__", "1")
        val secondScript = context.assets.open("magnet-search.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__QUERY_JSON__", JSONObject.quote("new query"))
            .replace("__PROFILE_JSON__", profile)
            .replace("__SESSION_JSON__", "2")
        val repeatedScript = context.assets.open("magnet-search.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__QUERY_JSON__", JSONObject.quote("new query"))
            .replace("__PROFILE_JSON__", profile)
            .replace("__SESSION_JSON__", "3")
        val page = """<html><body><a class="detail" href="https://custom.example/item">new query result</a></body></html>"""
        val detail = """<h2>new query result</h2><a href="magnet:?xt=urn:btih:3434343434343434343434343434343434343434">Magnet</a>"""
        val fetchStub = "window.fetch=function(){return Promise.resolve({ok:true,text:function(){return Promise.resolve(${JSONObject.quote(detail)})}})};"
        instrumentation.runOnMainSync {
            WebView(context).also { view ->
                web[0] = view
                view.settings.javaScriptEnabled = true
                view.addJavascriptInterface(bridge, "FreeMagnetResults")
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript(fetchStub + initialScript, null)
                        view.postDelayed({ view.evaluateJavascript(secondScript, null) }, 300)
                    }
                }
                view.loadDataWithBaseURL("https://custom.example/", page, "text/html", "UTF-8", null)
            }
        }
        try {
            assertTrue("second search did not scan the current query: $pageInfo", received.await(5, TimeUnit.SECONDS))
            assertEquals("new query result", title.get())
            instrumentation.runOnMainSync {
                web[0]?.evaluateJavascript("window.__fmpStopped=true;" + repeatedScript, null)
            }
            assertTrue("repeating the same query did not reset its search session: $pageInfo", repeatedReceived.await(5, TimeUnit.SECONDS))
            assertEquals("the same query starts a fresh scan session", 2, resultCount.get())
        } finally {
            instrumentation.runOnMainSync {
                web[0]?.apply {
                    evaluateJavascript("window.__fmpStopped=true;window.__fmpObserver&&window.__fmpObserver.disconnect()", null)
                    stopLoading()
                    removeJavascriptInterface("FreeMagnetResults")
                    destroy()
                }
            }
        }
    }

    @Test fun javascriptOnlyPagerScansTheEighthPageAfterAStaleTotal() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val firstPageInfo = CountDownLatch(1)
        val eighthPageInfo = CountDownLatch(1)
        val eighthPageResult = CountDownLatch(1)
        val reportedPage = java.util.concurrent.atomic.AtomicReference<JSONObject?>(null)
        val web = arrayOfNulls<WebView>(1)
        val bridge = object {
            @JavascriptInterface fun onResultsFrom(pageUrl: String, json: String) {
                val values = JSONArray(json)
                for (index in 0 until values.length()) {
                    if (values.optJSONObject(index)?.optString("title") == "page-eight.mkv") {
                        eighthPageResult.countDown()
                    }
                }
            }
            @JavascriptInterface fun onPageInfoFrom(pageUrl: String, json: String) {
                val info = JSONObject(json)
                reportedPage.set(info)
                if (info.optInt("page") == 7) firstPageInfo.countDown()
                if (info.optInt("page") == 8) eighthPageInfo.countDown()
            }
        }
        val scanner = context.assets.open("magnet-search.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__QUERY_JSON__", JSONObject.quote("demo"))
            .replace("__PROFILE_JSON__", scannerProfile(context, "https://clg.im/search?q=demo").toScannerJson().toString())
            .replace("__SESSION_JSON__", "1")
        val html = """
            <html><meta charset="utf-8"><body>
              <div>Total 5 pages</div><nav id="pager" class="layui-laypage"></nav><main id="results"></main>
              <script>
                const data={7:['page-seven.mkv','7777777777777777777777777777777777777777'],8:['page-eight.mkv','8888888888888888888888888888888888888888']};
                function render(page){
                  const row=data[page];
                  document.querySelector('#results').innerHTML='<article><h2>'+row[0]+'</h2><a href="magnet:?xt=urn:btih:'+row[1]+'&dn='+row[0]+'">magnet</a></article>';
                  document.querySelector('#pager').innerHTML=[4,5,6,7,8].map(n=>n===page?'<span class="layui-laypage-curr"><em>'+n+'</em></span>':'<a href="javascript:void(0)" onclick="return go('+n+')">'+n+'</a>').join('')+(page<8?'<a rel="next" href="javascript:void(0)" onclick="return go('+(page+1)+')">Next page</a>':'');
                }
                function go(page){render(page);return false;} window.__fmpAppPage=7; render(7);
              </script>
            </body></html>
        """.trimIndent()
        instrumentation.runOnMainSync {
            WebView(context).also { view ->
                web[0] = view
                view.settings.javaScriptEnabled = true
                view.addJavascriptInterface(bridge, "FreeMagnetResults")
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript(scanner, null)
                    }
                }
                view.loadDataWithBaseURL("https://clg.im/search?q=demo", html, "text/html", "UTF-8", null)
            }
        }
        try {
            assertTrue("initial page diagnostics timed out", firstPageInfo.await(3, TimeUnit.SECONDS))
            assertEquals(7, reportedPage.get()?.optInt("page"))
            val clickDone = CountDownLatch(1)
            val clickResult = java.util.concurrent.atomic.AtomicReference<String>()
            instrumentation.runOnMainSync {
                web[0]?.evaluateJavascript("window.__fmpNavigateSourcePage(8)") { value ->
                    clickResult.set(value)
                    clickDone.countDown()
                }
            }
            assertTrue("eighth page navigation timed out", clickDone.await(3, TimeUnit.SECONDS))
            assertEquals("true", clickResult.get())
            assertTrue("eighth page magnet was not scanned", eighthPageResult.await(3, TimeUnit.SECONDS))
            assertTrue("eighth page diagnostics were not reported", eighthPageInfo.await(3, TimeUnit.SECONDS))
            assertEquals(8, reportedPage.get()?.optInt("page"))
        } finally {
            instrumentation.runOnMainSync {
                web[0]?.apply {
                    evaluateJavascript("window.__fmpStopped=true", null)
                    stopLoading()
                    removeJavascriptInterface("FreeMagnetResults")
                    destroy()
                }
            }
        }
    }

    private fun scannerProfile(context: android.content.Context, url: String): SearchProviderProfile {
        val catalog = SearchProviderCatalog.load(context)
        val host = android.net.Uri.parse(url).host
        catalog.definitions.firstOrNull { definition ->
            definition.profile.matchesHost(host) || definition.legacyHomepages.any {
                android.net.Uri.parse(it).host.equals(host, ignoreCase = true)
            }
        }?.let { return it.profile }
        val provider = SearchProvider("Custom", "${android.net.Uri.parse(url).scheme}://$host/")
        return SearchProviderProfile(provider)
    }

    private fun scan(fixture: Fixture): List<JSONObject> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val expectedCount = fixture.expected.size
        val done = CountDownLatch(expectedCount)
        val pageInfoDone = CountDownLatch(1)
        val rows = Collections.synchronizedList(mutableListOf<JSONObject>())
        val pageInfo = java.util.concurrent.atomic.AtomicReference<JSONObject?>(null)
        val web = arrayOfNulls<WebView>(1)
        val bridge = object {
            @JavascriptInterface fun onResultsFrom(pageUrl: String, json: String) {
                val array = JSONArray(json)
                for (index in 0 until array.length()) {
                    val row = array.optJSONObject(index) ?: continue
                    synchronized(rows) {
                        val existing = rows.indexOfFirst { it.optString("source") == row.optString("source") }
                        if (existing < 0) {
                            rows.add(row)
                            done.countDown()
                        } else rows[existing] = row
                    }
                }
            }
            @JavascriptInterface fun onPageInfoFrom(pageUrl: String, json: String) {
                val info = JSONObject(json)
                pageInfo.set(info)
                pageInfoDone.countDown()
            }
        }
        val routeProfile = scannerProfile(context, fixture.baseUrl)
        val script = context.assets.open("magnet-search.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__QUERY_JSON__", JSONObject.quote(fixture.query))
            .replace("__PROFILE_JSON__", routeProfile.toScannerJson().toString())
            .replace("__SESSION_JSON__", "1")
        val fetchStub = "window.fetch=function(){return Promise.resolve({ok:true,text:function(){return Promise.resolve(${JSONObject.quote(fixture.detailHtml)})}})};"
        instrumentation.runOnMainSync {
            WebView(context).also { view ->
                web[0] = view
                view.settings.javaScriptEnabled = true
                view.addJavascriptInterface(bridge, "FreeMagnetResults")
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript(fetchStub + script, null)
                    }
                }
                view.loadDataWithBaseURL(fixture.baseUrl, fixture.searchHtml, "text/html", "UTF-8", null)
            }
        }
        try {
            assertTrue("${fixture.provider} WebView parser timed out; got=$rows, page=${pageInfo.get()}", done.await(12, TimeUnit.SECONDS))
            if (fixture.expectedScanComplete) {
                assertTrue("${fixture.provider} page diagnostics timed out", pageInfoDone.await(3, TimeUnit.SECONDS))
                val scannerDeadline = SystemClock.elapsedRealtime() + 8_000L
                while (SystemClock.elapsedRealtime() < scannerDeadline && pageInfo.get()?.optBoolean("complete") != true) SystemClock.sleep(100L)
                assertTrue("${fixture.provider} search page stayed loading after its results arrived", pageInfo.get()?.optBoolean("complete") == true)
            }
            fixture.expectedNextPage?.let { expected ->
                // Result delivery and page diagnostics are separate JavaScript
                // bridge callbacks. Do not race the diagnostics callback after
                // the last result has arrived.
                assertTrue("${fixture.provider} page diagnostics timed out", pageInfoDone.await(3, TimeUnit.SECONDS))
                val info = pageInfo.get()
                assertTrue("${fixture.provider} source-page URL was not detected: $info", info?.optString("next").orEmpty().contains(expected))
                assertEquals("${fixture.provider} app page must match source page; info=$info", 1, info?.optInt("page"))
                assertTrue("${fixture.provider} page count must include the next source page: $info", (info?.optInt("totalPages") ?: 0) >= 2)
            }
            fixture.expectedTotalPages?.let { expected ->
                assertTrue("${fixture.provider} total page count was not detected: ${pageInfo.get()}", (pageInfo.get()?.optInt("totalPages") ?: 0) >= expected)
            }
            if (fixture.expectedNativeClick) {
                assertTrue("${fixture.provider} page diagnostics timed out", pageInfoDone.await(3, TimeUnit.SECONDS))
                val clickDone = CountDownLatch(1)
                val clickResult = java.util.concurrent.atomic.AtomicReference<String>()
                instrumentation.runOnMainSync {
                    web[0]?.evaluateJavascript("window.__fmpNavigateSourcePage(2)") { value -> clickResult.set(value); clickDone.countDown() }
                }
                assertTrue("${fixture.provider} native next-page click timed out", clickDone.await(3, TimeUnit.SECONDS))
                assertEquals("true", clickResult.get())
                val sourceClickDone = CountDownLatch(1)
                val sourceClick = java.util.concurrent.atomic.AtomicReference<String>()
                instrumentation.runOnMainSync {
                    web[0]?.evaluateJavascript("String(window.__sourcePageClicked||'')") { value -> sourceClick.set(value.trim('"')); sourceClickDone.countDown() }
                }
                assertTrue("${fixture.provider} source click result timed out", sourceClickDone.await(3, TimeUnit.SECONDS))
                assertEquals("2", sourceClick.get())
            }
            return synchronized(rows) { rows.toList() }
        } finally {
            instrumentation.runOnMainSync {
                web[0]?.apply {
                    evaluateJavascript("window.__fmpStopped=true", null)
                    stopLoading()
                    removeJavascriptInterface("FreeMagnetResults")
                    destroy()
                }
            }
        }
    }
}
