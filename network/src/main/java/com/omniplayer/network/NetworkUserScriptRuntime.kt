package com.omniplayer.network

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 用户脚本运行环境。
 * 提供文档开始注入（含 iframe）、最小 GM API 桥、控制台诊断和媒体地址回传。
 * 属于通用 userscript 宿主；脚本可用 `omniSubmitMedia` 回传 URL 或播放描述：
 * `{url, mimeType, headers, drm: {schemeUuid, licenseUri, requestHeaders}}`。
 */
class NetworkUserScriptRuntime(
    private val context: Context,
    private val webView: WebView,
    private val scope: CoroutineScope,
    private val onStatus: (String) -> Unit,
    private val onMedia: (String) -> Unit,
    private val onOpenTab: (String) -> Unit
) {
    private var wrapper: String? = null
    private var namespace: String = "default"
    private val handlers = mutableListOf<ScriptHandler>()
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    /** 在 WebView 创建后调用，注册 GM 接口。 */
    fun install() {
        runCatching { webView.addJavascriptInterface(GmBridge(), BRIDGE_NAME) }
            .onFailure { onStatus("脚本接口初始化失败：${it.localizedMessage ?: "未知错误"}") }
    }

    /** 脚本加载完成后调用；会解析元数据、预取 @require、注册文档开始注入并补偿当前页面。 */
    fun start(scriptCode: String, sourceKey: String) {
        if (wrapper != null) return
        namespace = sourceKey.take(120).ifBlank { "default" }
        scope.launch(Dispatchers.IO) {
            val metadata = UserScriptMetadata.parse(scriptCode)
            val requires = loadScriptDependencies(metadata.requires, ::fetchText)
            val body = buildString {
                requires.forEach { append(it).append("\n;\n") }
                append(scriptCode)
            }
            val code = buildWrapper(body, metadata.runAtStart)
            webView.post {
                wrapper = code
                registerDocumentStart(code, metadata.matches)
                injectCurrentPage()
                val mode = if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    "文档开始"
                } else {
                    "页面加载后"
                }
                onStatus("脚本已注入（$mode）")
            }
        }
    }

    /** 页面加载完成后的主 frame 补偿注入；重复执行由脚本内的标记拦截。 */
    fun injectCurrentPage() {
        val code = wrapper ?: return
        runCatching { webView.evaluateJavascript(code, null) }
            .onFailure { onStatus("脚本注入失败：${it.localizedMessage ?: "未知错误"}") }
    }

    /** 接收 WebChromeClient 的控制台输出，只把错误级别反馈给界面。 */
    fun reportConsole(message: String, line: Int, source: String, level: Int) {
        val text = message.trim()
        if (text.isBlank()) return
        Log.d(TAG, "console(level=$level) $text @$source:$line")
        val looksLikeError = level >= 3 || text.contains("error", true) || text.contains("exception", true)
        if (looksLikeError) onStatus("脚本控制台：${text.take(140)}")
    }

    fun release() {
        handlers.forEach { runCatching { it.remove() } }
        handlers.clear()
        runCatching { webView.removeJavascriptInterface(BRIDGE_NAME) }
        wrapper = null
    }

    private fun registerDocumentStart(code: String, matches: List<String>) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        runCatching {
            handlers += WebViewCompat.addDocumentStartJavaScript(webView, code, allowedOrigins(matches))
        }.onFailure {
            onStatus("文档开始注入不可用，已回退：${it.localizedMessage ?: "未知错误"}")
        }
    }

    private fun allowedOrigins(matches: List<String>): Set<String> {
        if (matches.isEmpty()) return setOf("*")
        val rules = mutableSetOf<String>()
        for (pattern in matches) {
            if (!pattern.contains("://")) continue
            val scheme = pattern.substringBefore("://")
            val host = pattern.substringAfter("://").substringBefore("/")
            if (host.isBlank()) continue
            when (scheme) {
                "*" -> {
                    rules += "http://$host"
                    rules += "https://$host"
                }
                "http", "https" -> rules += "$scheme://$host"
            }
        }
        return rules.ifEmpty { setOf("*") }
    }

    private fun buildWrapper(body: String, runAtStart: Boolean): String {
        val schedule = if (runAtStart) {
            "__omniRun();"
        } else {
            "if (document.readyState === 'loading') { document.addEventListener('DOMContentLoaded', __omniRun, { once: true }); } else { __omniRun(); }"
        }
        return """
            (function(){
              $GM_SETUP
              if (window.__omniUserScriptRan) return;
              window.__omniUserScriptRan = true;
              function __omniRun(){
                try {
                  $body
                } catch (error) {
                  try { window.OmniUserScript.report('脚本执行异常: ' + (error && error.stack ? error.stack : String(error))); } catch (_) {}
                }
              }
              $schedule
            })();
        """.trimIndent()
    }

    private fun fetchText(address: String): String? {
        if (!isHttpUrl(address)) return null
        val connection = runCatching { URL(address).openConnection() as HttpURLConnection }.getOrNull() ?: return null
        return try {
            connection.connectTimeout = REQUIRE_TIMEOUT_MS
            connection.readTimeout = REQUIRE_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            if (connection.responseCode !in 200..299) return null
            val text = connection.inputStream.use { readLimited(it) }
            text.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun executeRequest(json: JSONObject): Triple<Boolean, Int, String> {
        val address = json.optString("url")
        if (!isHttpUrl(address)) return Triple(false, 0, "仅支持 HTTP/HTTPS 地址")
        val method = json.optString("method", "GET").uppercase()
        val timeout = json.optInt("timeout", DEFAULT_TIMEOUT_MS).coerceIn(1000, MAX_TIMEOUT_MS)
        val connection = URL(address).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = method
            connection.connectTimeout = timeout
            connection.readTimeout = timeout
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            json.optJSONObject("headers")?.let { headers ->
                headers.keys().forEach { key ->
                    val value = headers.optString(key)
                    if (key.isNotBlank() && value.isNotBlank()) connection.setRequestProperty(key, value)
                }
            }
            val data = if (json.isNull("data")) null else json.optString("data").takeIf { it.isNotEmpty() }
            if (data != null && method != "GET" && method != "HEAD") {
                connection.doOutput = true
                connection.outputStream.use { it.write(data.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { readLimited(it) }.orEmpty()
            Triple(status in 200..299, status, body)
        } catch (error: Exception) {
            Triple(false, 0, error.localizedMessage ?: "请求失败")
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun readLimited(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_RESPONSE_BYTES) break
            output.write(buffer, 0, read)
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    private fun publishResult(id: String, ok: Boolean, status: Int, body: String) {
        val script = "window.__omniGmDone && window.__omniGmDone(" +
            "${JSONObject.quote(id)}, $ok, $status, ${JSONObject.quote(body)})"
        webView.post { runCatching { webView.evaluateJavascript(script, null) } }
    }

    private fun isHttpUrl(raw: String): Boolean = runCatching {
        val url = URL(raw)
        url.protocol == "http" || url.protocol == "https"
    }.getOrDefault(false)

    private fun prefKey(key: String): String = "$namespace::$key"

    @SuppressLint("AddJavascriptInterface")
    private inner class GmBridge {
        @JavascriptInterface
        fun get(key: String): String? = runCatching { prefs.getString(prefKey(key), null) }.getOrNull()

        @JavascriptInterface
        fun set(key: String, value: String) {
            runCatching { prefs.edit().putString(prefKey(key), value).apply() }
        }

        @JavascriptInterface
        fun delete(key: String) {
            runCatching { prefs.edit().remove(prefKey(key)).apply() }
        }

        @JavascriptInterface
        fun log(level: String, message: String) {
            Log.d(TAG, "[$level] ${message.take(500)}")
        }

        @JavascriptInterface
        fun report(message: String) {
            Log.w(TAG, message.take(1000))
            webView.post { onStatus("脚本异常：${message.take(140)}") }
        }

        @JavascriptInterface
        fun request(payload: String) {
            val json = runCatching { JSONObject(payload) }.getOrNull() ?: return
            val id = json.optString("id")
            if (id.isBlank()) return
            scope.launch(Dispatchers.IO) {
                val result = runCatching { executeRequest(json) }
                    .getOrElse { Triple(false, 0, it.localizedMessage ?: "请求失败") }
                publishResult(id, result.first, result.second, result.third)
            }
        }

        @JavascriptInterface
        fun submitMedia(media: String) {
            val url = runCatching { JSONObject(media).optString("url") }.getOrDefault(media)
            if (!isHttpUrl(url)) return
            webView.post { onMedia(media) }
        }

        @JavascriptInterface
        fun openTab(address: String) {
            if (!isHttpUrl(address)) return
            webView.post { onOpenTab(address) }
        }
    }

    private companion object {
        const val TAG = "OmniUserScript"
        const val BRIDGE_NAME = "OmniUserScript"
        const val PREFS = "network-userscript-storage"
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
        const val DEFAULT_TIMEOUT_MS = 15_000
        const val MAX_TIMEOUT_MS = 30_000
        const val REQUIRE_TIMEOUT_MS = 15_000
        const val MAX_RESPONSE_BYTES = 1024 * 1024
    }
}

/** userscript 头部元数据的最小解析结果。 */
internal data class UserScriptMetadata(
    val runAtStart: Boolean,
    val matches: List<String>,
    val requires: List<String>
) {
    companion object {
        private val blockRegex = Regex("==UserScript==([\\s\\S]*?)==/UserScript==")
        private val matchRegex = Regex("(?m)^\\s*//\\s*@match\\s+(.+)$")
        private val includeRegex = Regex("(?m)^\\s*//\\s*@include\\s+(.+)$")
        private val requireRegex = Regex("(?m)^\\s*//\\s*@require\\s+(.+)$")
        private val runAtRegex = Regex("(?m)^\\s*//\\s*@run-at\\s+(.+)$")

        fun parse(code: String): UserScriptMetadata {
            val block = blockRegex.find(code)?.groupValues?.getOrNull(1).orEmpty()
            fun values(regex: Regex): List<String> =
                regex.findAll(block).map { it.groupValues[1].trim() }.filter { it.isNotBlank() }.toList()
            return UserScriptMetadata(
                runAtStart = values(runAtRegex).any { it.contains("document-start", true) },
                matches = values(matchRegex) + values(includeRegex),
                requires = values(requireRegex).filter { it.startsWith("http", true) }
            )
        }
    }
}

private const val GM_SETUP = """
(function(){
  if (window.__omniGmSetup) return;
  window.__omniGmSetup = true;
  var pending = {};
  var seq = 0;
  function bridge(){ return window.OmniUserScript; }
  window.GM_xmlhttpRequest = function(details){
    details = details || {};
    var api = bridge();
    if (!api){ try { details.onerror && details.onerror({ error: 'bridge unavailable' }); } catch (e) {} return; }
    var id = 'r' + (++seq);
    pending[id] = details;
    try {
      api.request(JSON.stringify({
        id: id,
        method: details.method || 'GET',
        url: details.url || '',
        headers: details.headers || {},
        data: details.data == null ? null : String(details.data),
        timeout: details.timeout || 0
      }));
    } catch (error) {
      delete pending[id];
      try { details.onerror && details.onerror({ error: String(error) }); } catch (e) {}
    }
  };
  window.__omniGmDone = function(id, ok, status, body){
    var details = pending[id];
    if (!details) return;
    delete pending[id];
    var response = { status: status, statusText: '', responseText: body, response: body, finalUrl: details.url, readyState: 4 };
    try {
      if (ok) { if (typeof details.onload === 'function') details.onload(response); }
      else if (typeof details.onerror === 'function') details.onerror({ status: status, error: body });
      if (typeof details.onloadend === 'function') details.onloadend(response);
    } catch (error) {}
  };
  window.GM_getValue = function(key, fallback){
    try { var value = bridge().get(String(key)); return (value === null || value === undefined) ? fallback : value; }
    catch (error) { return fallback; }
  };
  window.GM_setValue = function(key, value){ try { bridge().set(String(key), String(value)); } catch (error) {} };
  window.GM_deleteValue = function(key){ try { bridge().delete(String(key)); } catch (error) {} };
  window.GM_log = function(){
    var parts = [];
    for (var i = 0; i < arguments.length; i++) parts.push(String(arguments[i]));
    try { bridge().log('info', parts.join(' ')); } catch (error) {}
  };
  window.GM_addStyle = function(css){
    var style = document.createElement('style');
    style.textContent = String(css);
    (document.head || document.documentElement).appendChild(style);
    return style;
  };
  window.GM_openInTab = function(url){
    try { bridge().openTab(String(url || '')); } catch (error) {}
  };
  window.unsafeWindow = window;
  window.omniSubmitMedia = function(media){
    try { bridge().submitMedia(typeof media === 'string' ? media : JSON.stringify(media)); } catch (error) {}
  };
})();
"""
