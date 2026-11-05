package com.omniplayer.network

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NetworkHomeActivity : ComponentActivity() {
    private var browser: WebView? = null
    private var fullScreenView: View? = null
    private var fullScreenCallback: WebChromeClient.CustomViewCallback? = null
    private var oldSystemUi = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF087F79))) {
                var sites by remember { mutableStateOf(NetworkSites.load(this@NetworkHomeActivity).filter { it.enabled }) }
                var selectedId by remember { mutableStateOf(NetworkSites.selected(this@NetworkHomeActivity)) }
                var query by remember { mutableStateOf("") }
                var currentUrl by remember { mutableStateOf("") }
                var showHistory by remember { mutableStateOf(false) }
                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            sites = NetworkSites.load(this@NetworkHomeActivity).filter { it.enabled }
                            selectedId = NetworkSites.selected(this@NetworkHomeActivity)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }
                val site = sites.firstOrNull { it.id == selectedId } ?: sites.firstOrNull() ?: NetworkSites.defaults.first()
                val history = remember(showHistory) { NetworkSites.history(this@NetworkHomeActivity) }
                BackHandler {
                    when {
                        showHistory -> showHistory = false
                        browser?.canGoBack() == true -> browser?.goBack()
                        else -> finish()
                    }
                }
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (browser?.canGoBack() == true) browser?.goBack() else finish() }) {
                            Icon(Icons.Default.ArrowBack, "返回")
                        }
                        Text("网络播放", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Box {
                            var expanded by remember { mutableStateOf(false) }
                            TextButton(onClick = { expanded = true }) { Text(site.name, maxLines = 1) }
                            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                sites.forEach { item ->
                                    DropdownMenuItem(text = { Text(item.name) }, onClick = {
                                        selectedId = item.id
                                        NetworkSites.select(this@NetworkHomeActivity, item.id)
                                        currentUrl = item.homepage
                                        browser?.loadUrl(item.homepage)
                                        expanded = false
                                    })
                                }
                            }
                        }
                        IconButton(onClick = { showHistory = true }) { Icon(Icons.Default.History, "搜索历史") }
                        IconButton(onClick = { startActivity(android.content.Intent(this@NetworkHomeActivity, NetworkSettingsActivity::class.java)) }) { Icon(Icons.Default.Settings, "视频网站设置") }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("搜索${site.name}视频") },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = {
                                val value = query.trim()
                                if (value.isNotEmpty()) {
                                    NetworkSites.addHistory(this@NetworkHomeActivity, value)
                                    currentUrl = site.searchUrl(value)
                                    browser?.loadUrl(currentUrl)
                                }
                            })
                        )
                        IconButton(onClick = {
                            val value = query.trim()
                            if (value.isNotEmpty()) {
                                NetworkSites.addHistory(this@NetworkHomeActivity, value)
                                currentUrl = site.searchUrl(value)
                                browser?.loadUrl(currentUrl)
                            }
                        }) { Icon(Icons.Default.Search, "搜索") }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context -> createBrowser(context).also { browser = it; it.loadUrl(currentUrl.ifBlank { site.homepage }) } },
                        update = { view -> if (currentUrl.isNotBlank() && view.url != currentUrl) view.loadUrl(currentUrl) }
                    )
                }
                if (showHistory) Dialog(onDismissRequest = { showHistory = false }) {
                    Surface(shape = MaterialTheme.shapes.large) {
                        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("搜索历史", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                TextButton(onClick = { NetworkSites.clearHistory(this@NetworkHomeActivity); showHistory = false }) { Text("清空") }
                            }
                            LazyColumn {
                                items(history, key = { it }) { term ->
                                    TextButton(onClick = {
                                        query = term
                                        currentUrl = site.searchUrl(term)
                                        browser?.loadUrl(currentUrl)
                                        showHistory = false
                                    }, modifier = Modifier.fillMaxWidth()) { Text(term, modifier = Modifier.fillMaxWidth()) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun createBrowser(context: Context): WebView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme.orEmpty()
                if (scheme != "https" && scheme != "http") return true
                if (request.isForMainFrame && request.url.path.orEmpty().substringAfterLast('/').substringBefore('?').substringAfterLast('.').lowercase() in setOf("mp4", "m3u8", "webm", "mkv", "mov")) {
                    startActivity(android.content.Intent(this@NetworkHomeActivity, NetworkPlayerActivity::class.java)
                        .putExtra(NetworkPlayerActivity.EXTRA_URL, request.url.toString())
                        .putExtra(NetworkPlayerActivity.EXTRA_TITLE, request.url.lastPathSegment.orEmpty())
                        .putExtra(NetworkPlayerActivity.EXTRA_REFERER, view.url.orEmpty())
                        .putExtra(NetworkPlayerActivity.EXTRA_USER_AGENT, view.settings.userAgentString)
                        .putExtra(NetworkPlayerActivity.EXTRA_COOKIE, CookieManager.getInstance().getCookie(request.url.toString()).orEmpty()))
                    return true
                }
                return false
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (fullScreenView != null) { callback.onCustomViewHidden(); return }
                fullScreenView = view
                fullScreenCallback = callback
                oldSystemUi = window.decorView.systemUiVisibility
                window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
                (window.decorView as? FrameLayout)?.addView(view, FrameLayout.LayoutParams(-1, -1))
            }

            override fun onHideCustomView() { hideCustomView() }
        }
        setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            enqueueDownload(url, userAgent, contentDisposition, mimeType, browser?.url.orEmpty())
        })
    }

    private fun enqueueDownload(url: String, userAgent: String, disposition: String, mimeType: String, referer: String) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return
        val name = android.webkit.URLUtil.guessFileName(url, disposition, mimeType)
        val customTree = NetworkSites.downloadTree(this)
        if (customTree != null) {
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(this@NetworkHomeActivity, Uri.parse(customTree))
                            ?: error("下载目录不可用")
                        val output = root.createFile(mimeType.ifBlank { "application/octet-stream" }, name) ?: error("无法创建下载文件")
                        val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                        connection.instanceFollowRedirects = true
                        connection.connectTimeout = 15000
                        connection.readTimeout = 30000
                        connection.setRequestProperty("User-Agent", userAgent)
                        referer.takeIf(String::isNotBlank)?.let { connection.setRequestProperty("Referer", it) }
                        CookieManager.getInstance().getCookie(url)?.takeIf(String::isNotBlank)?.let { connection.setRequestProperty("Cookie", it) }
                        connection.connect()
                        check(connection.responseCode in 200..299) { "网站返回 ${connection.responseCode}" }
                        contentResolver.openOutputStream(output.uri, "w")?.use { sink -> connection.inputStream.use { it.copyTo(sink) } }
                            ?: error("无法写入下载文件")
                        connection.disconnect()
                        output.uri
                    }
                }
                result.onSuccess { Toast.makeText(this@NetworkHomeActivity, "已保存到所选目录", Toast.LENGTH_LONG).show() }
                    .onFailure { Toast.makeText(this@NetworkHomeActivity, "下载失败：${it.localizedMessage}", Toast.LENGTH_LONG).show() }
            }
            return
        }
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(name)
            setDescription("网络播放下载")
            setMimeType(mimeType)
            addRequestHeader("User-Agent", userAgent)
            referer.takeIf(String::isNotBlank)?.let { addRequestHeader("Referer", it) }
            CookieManager.getInstance().getCookie(url)?.takeIf(String::isNotBlank)?.let { addRequestHeader("Cookie", it) }
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalFilesDir(this@NetworkHomeActivity, Environment.DIRECTORY_DOWNLOADS, "OmniPlayer/Network/$name")
        }
        runCatching { (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request) }
            .onSuccess { Toast.makeText(this, "已加入下载任务", Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(this, "无法下载：${it.localizedMessage}", Toast.LENGTH_LONG).show() }
    }

    private fun hideCustomView() {
        val view = fullScreenView ?: return
        (view.parent as? FrameLayout)?.removeView(view)
        fullScreenView = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility = oldSystemUi
        fullScreenCallback?.onCustomViewHidden()
        fullScreenCallback = null
    }

    override fun onBackPressed() {
        if (fullScreenView != null) hideCustomView() else super.onBackPressed()
    }

    override fun onDestroy() {
        hideCustomView()
        browser?.apply { stopLoading(); loadUrl("about:blank"); clearHistory(); removeAllViews(); destroy() }
        browser = null
        super.onDestroy()
    }
}
