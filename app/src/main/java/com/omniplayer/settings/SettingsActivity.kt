package com.omniplayer.settings

import com.omniplayer.core.ui.OmniActionButton

import com.omniplayer.core.ui.DeviceDirectoryBrowserDialog
import com.omniplayer.core.ui.DeviceFileBrowserDialog
import com.omniplayer.core.*
import com.omniplayer.live.*
import com.omniplayer.magnet.*
import com.omniplayer.network.NetworkSettingsActivity
import com.omniplayer.movie.MovieSettingsActivity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : ComponentActivity() {
    private var attemptedPendingUpdate = false
    private var directorySelected: ((String) -> Unit)? = null
    private var hadAllFilesAccess = false

    private fun importCustomFont(source: java.io.File): Boolean {
        val result = runCatching {
            require(source.extension.lowercase() in setOf("ttf", "otf")) { "请选择 TTF 或 OTF 字体文件" }
            require(source.length() in 1..(40L * 1024 * 1024)) { "字体文件为空或超过 40 MB" }
            val temp = java.io.File(filesDir, "font-import.tmp")
            source.inputStream().use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            android.graphics.Typeface.createFromFile(temp)
            val target = java.io.File(filesDir, "custom-font.ttf")
            if (target.exists()) check(target.delete()) { "无法替换旧字体" }
            check(temp.renameTo(target)) { "无法保存字体文件" }
            SettingsStore.prefs(this).edit().putString("font-face", "自定义").apply()
        }.onFailure { android.widget.Toast.makeText(this, "字体导入失败：${it.localizedMessage}", android.widget.Toast.LENGTH_LONG).show() }
        return result.isSuccess
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hadAllFilesAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        val prefs = SettingsStore.prefs(this)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF087F79))) {
                var updateRelease by remember { mutableStateOf<AppUpdater.Release?>(null) }
                var updateStatus by remember { mutableStateOf("") }
                var checkingUpdate by remember { mutableStateOf(false) }
                var autoUpdate by remember { mutableStateOf(prefs.getBoolean("auto-update-check", true)) }
                val updateScope = rememberCoroutineScope()
                val entrySection = intent.getStringExtra("section") ?: "menu"
                // 旋转屏幕会重建 Activity，必须用 rememberSaveable 保留当前分类，
                // 否则会退回到入口菜单。
                var section by rememberSaveable { mutableStateOf(entrySection) }
                BackHandler(enabled = section != entrySection) { section = "menu" }
                var download by remember { mutableStateOf(SettingsStore.root(this, true).absolutePath) }
                var downloads by remember { mutableStateOf(SettingsStore.maxDownloads(this).toString()) }
                var providers by remember { mutableStateOf(SearchEngineStore.load(this)) }
                var engine by remember { mutableStateOf(prefs.getString("search-name", SearchEngineStore.defaultName()) ?: SearchEngineStore.defaultName()) }
                var message by remember { mutableStateOf("") }
                var directoryMessage by remember { mutableStateOf("") }
                var showDirectoryPickerPrompt by remember { mutableStateOf(false) }
                var showFolderChooser by remember { mutableStateOf(false) }
                var folderTarget by remember { mutableStateOf("下载") }
                var folderRoot by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var folderPath by remember { mutableStateOf(download) }
                var showFontChooser by remember { mutableStateOf(false) }
                var fontRoot by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var fontPath by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var importedFontFace by remember { mutableStateOf<String?>(null) }
                var updateDownloadPercent by remember { mutableStateOf<Int?>(null) }
                var updateDownloadDetail by remember { mutableStateOf("") }
                var deferInstallPrompt by remember { mutableStateOf(false) }
                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) {
                        providers = SearchEngineStore.load(this@SettingsActivity)
                        engine = prefs.getString("search-name", SearchEngineStore.defaultName()) ?: SearchEngineStore.defaultName()
                    } }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }
                LaunchedEffect(Unit) {
                    while (true) {
                        val state = prefs.getString("update-state", "") ?: ""
                        val downloaded = prefs.getLong("update-bytes", 0L)
                        val total = prefs.getLong("update-total", 0L)
                        updateDownloadPercent = when { state == "ready" -> 100; total > 0 -> (downloaded * 100 / total).toInt().coerceIn(0, 99); else -> null }
                        updateDownloadDetail = when (state) {
                            "downloading" -> "正在下载更新：${bytesForUpdate(downloaded)} / ${if (total > 0) bytesForUpdate(total) else "计算大小中"}"
                            "queued" -> "更新已排队，准备继续下载。"
                            "paused" -> "更新已暂停，已下载内容会保留。"
                            "failed" -> "下载中断，已保留已下载内容，可继续更新。"
                            "ready" -> "下载完成，正在等待系统安装确认。"
                            else -> ""
                        }
                        kotlinx.coroutines.delay(750)
                    }
                }
                LaunchedEffect(updateDownloadDetail) { if (updateDownloadDetail != "下载完成，正在等待系统安装确认。") deferInstallPrompt = false }
                val pkg = packageManager.getPackageInfo(packageName, 0)

                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (section == entrySection) finish() else section = "menu" }) { Icon(Icons.Default.ArrowBack, if (section == entrySection) "返回" else "返回设置分类") }
                        Text(when(section) { "magnet" -> "磁播设置"; "general" -> "通用设置"; "about" -> "软件说明"; else -> "设置" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                    }
                    when (section) {
                        "menu" -> Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SettingCategory("直播设置", onClick = { startActivity(Intent(this@SettingsActivity, IptvSettingsActivity::class.java)) })
                            SettingCategory("磁播设置", onClick = { section = "magnet" })
                            SettingCategory("网播设置", onClick = { startActivity(Intent(this@SettingsActivity, NetworkSettingsActivity::class.java)) })
                            SettingCategory("影播设置", onClick = { startActivity(Intent(this@SettingsActivity, MovieSettingsActivity::class.java)) })
                            SettingCategory("通用设置", onClick = { section = "general" })
                            SettingCategory("软件说明", onClick = { section = "about" })
                        }
                        "general" -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            FontSettings(onImport = {
                                if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                                    android.widget.Toast.makeText(this@SettingsActivity, "请先允许 OmniPlayer 管理文件，然后再次打开字体选择。", android.widget.Toast.LENGTH_LONG).show()
                                    runCatching { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) }
                                        .onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                                } else {
                                    fontRoot = Environment.getExternalStorageDirectory().canonicalPath
                                    fontPath = fontRoot
                                    showFontChooser = true
                                }
                            }, importedFace = importedFontFace)
                            HorizontalDivider()
                            BackgroundSettings()
                        }
                        "about" -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("OmniPlayer", style = MaterialTheme.typography.headlineSmall)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("自动检查并提醒更新", style = MaterialTheme.typography.titleMedium)
                                    Text("每次启动最多提醒一次；关闭后仍可手动检查。", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(checked = autoUpdate, onCheckedChange = {
                                    autoUpdate = it
                                    prefs.edit().putBoolean("auto-update-check", it).apply()
                                })
                            }
                            OutlinedButton(enabled = !checkingUpdate, onClick = {
                                checkingUpdate = true
                                updateStatus = "正在检查更新…"
                                updateScope.launch {
                                    val result = runCatching { AppUpdater.latest(this@SettingsActivity, forceRefresh = true) }
                                    checkingUpdate = false
                                    result.onSuccess { release ->
                                        updateRelease = release
                                        updateStatus = if (release == null) "已是最新版本，或暂无可用更新。" else "发现版本 ${release.version}。"
                                    }.onFailure { updateStatus = "检查失败：${it.localizedMessage}" }
                                }
                            }, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text(if (checkingUpdate) "检查中…" else "立即检查更新") }
                            Text(updateStatus, style = MaterialTheme.typography.bodySmall)
                            if (updateDownloadDetail.isNotBlank()) {
                                Text(updateDownloadDetail, style = MaterialTheme.typography.bodySmall)
                                val progress = updateDownloadPercent
                                if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                else LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                                if (progress != null) Text("${progress}%", style = MaterialTheme.typography.labelSmall)
                                val updateState = prefs.getString("update-state", "") ?: ""
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (updateState == "downloading" || updateState == "queued")
                                        OutlinedButton(onClick = { AppUpdater.pause(this@SettingsActivity) }) { Text("暂停更新") }
                                    if (updateState == "paused" || updateState == "failed")
                                        Button(onClick = { AppUpdater.resume(this@SettingsActivity) }) { Text("继续更新") }
                                    if (updateState == "ready")
                                        Button(onClick = { prefs.getString("pending-update-apk", null)?.let { AppUpdater.install(this@SettingsActivity, java.io.File(it)) } }) { Text("立即安装") }
                                }
                            }
                            updateRelease?.let { release -> AlertDialog(
                                onDismissRequest = { updateRelease = null },
                                title = { Text("更新到 ${release.version}？") },
                                text = { Text(buildString { append("更新包下载后会打开系统安装确认；原有设置与已下载文件会保留。"); if (release.notes.isNotBlank()) { append("\n\n更新说明：\n"); append(release.notes.take(1800)) } }) },
                                confirmButton = { TextButton(onClick = {
                                    updateScope.launch(Dispatchers.IO) {
                                        runCatching { AppUpdater.enqueue(this@SettingsActivity, release) }
                                            .onSuccess { withContext(Dispatchers.Main) { updateStatus = "更新包已加入下载，完成后会提示安装。" } }
                                            .onFailure { withContext(Dispatchers.Main) { updateStatus = "下载失败：${it.localizedMessage}" } }
                                    }
                                    updateRelease = null
                                }) { Text("下载并更新") } },
                                dismissButton = { TextButton(onClick = { updateRelease = null }) { Text("取消") } }
                            ) }
                            if (updateDownloadDetail == "下载完成，正在等待系统安装确认。" && !deferInstallPrompt) AlertDialog(
                                onDismissRequest = { deferInstallPrompt = true },
                                title = { Text("下载完成") },
                                text = { Text("更新安装包已准备好。现在打开系统安装确认吗？") },
                                confirmButton = { TextButton(onClick = { prefs.getString("pending-update-apk", null)?.let { AppUpdater.install(this@SettingsActivity, java.io.File(it)) } }) { Text("立即安装") } },
                                dismissButton = { TextButton(onClick = { deferInstallPrompt = true }) { Text("稍后") } }
                            )
                            Text("版本：${pkg.versionName}")
                        }
                        "magnet" -> Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("\u6700\u5927\u4efb\u52a1\u6570", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(
                                downloads,
                                { downloads = it },
                                label = { Text("\u6700\u5927\u540c\u65f6\u4e0b\u8f7d\u6570\u91cf\uff081\u201320\uff09") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("\u641c\u7d22\u5f15\u64ce", style = MaterialTheme.typography.titleMedium)
                            SearchEngineManagementPanel(
                                context = this@SettingsActivity,
                                engines = providers,
                                selectedName = engine,
                                onEnginesChanged = { providers = it },
                                onSelectionChanged = { selected ->
                                    engine = selected.name
                                    prefs.edit().putString("search-name", selected.name)
                                        .putString("search-url", selected.homepage).apply()
                                }
                            )
                            Text("\u4e0b\u8f7d\u4f4d\u7f6e", style = MaterialTheme.typography.titleMedium)
                            Text(download, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            OmniActionButton(onClick = {
                                directorySelected = { path ->
                                    val selected = SettingsStore.validateRoot(path)
                                    download = selected.absolutePath
                                    prefs.edit().putString("download-path", selected.absolutePath).apply()
                                    FeatureDownloadDirectories.setPath(this@SettingsActivity, "magnet", selected.absolutePath)
                                    TorrentTasks.schedule()
                                    directoryMessage = "\u5df2\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939"
                                }
                                folderTarget = "\u4e0b\u8f7d"
                                folderPath = download
                                folderRoot = Environment.getExternalStorageDirectory().canonicalPath
                                val current = java.io.File(folderPath).let { if (it.isDirectory) it.canonicalPath else folderRoot }
                                folderPath = if (current == folderRoot || current.startsWith(folderRoot + java.io.File.separator)) current else folderRoot
                                showDirectoryPickerPrompt = true
                            }, modifier = Modifier.fillMaxWidth()) { Text("\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939") }
                            Text(directoryMessage, style = MaterialTheme.typography.bodySmall)
                            if (showDirectoryPickerPrompt) AlertDialog(
                                onDismissRequest = { showDirectoryPickerPrompt = false; directorySelected = null },
                                title = { Text("\u9009\u62e9\u5b58\u50a8\u6587\u4ef6\u5939") },
                                text = { Text("\u4f7f\u7528\u5e94\u7528\u5185\u6587\u4ef6\u5939\u9009\u62e9\u5668\u3002\u53ef\u6309\u201c\u8fd4\u56de\u4e0a\u7ea7\u201d\u6d4f\u89c8\uff0c\u4e5f\u53ef\u968f\u65f6\u53d6\u6d88\uff0c\u4e0d\u4f1a\u4fee\u6539\u5f53\u524d\u4e0b\u8f7d\u4f4d\u7f6e\u3002") },
                                confirmButton = { TextButton(onClick = {
                                    showDirectoryPickerPrompt = false
                                    showFolderChooser = true
                                }) { Text("\u5f00\u59cb\u6d4f\u89c8") } },
                                dismissButton = { TextButton(onClick = { showDirectoryPickerPrompt = false; directorySelected = null }) { Text("\u53d6\u6d88\u5e76\u8fd4\u56de") } }
                            )
                            if (showFolderChooser) DeviceDirectoryBrowserDialog(
                                title = "\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939",
                                initialDirectory = java.io.File(folderPath),
                                navigationRoot = java.io.File(folderRoot),
                                onDismiss = { showFolderChooser = false; directorySelected = null },
                                onSelected = { selected ->
                                    runCatching { SettingsStore.validateRoot(selected.absolutePath) }
                                        .onSuccess { directorySelected?.invoke(it.absolutePath); directorySelected = null; showFolderChooser = false }
                                        .onFailure { directoryMessage = "\u76ee\u5f55\u4e0d\u53ef\u7528\uff1a${it.localizedMessage}"; directorySelected = null; showFolderChooser = false }
                                }
                            )
                            OmniActionButton(onClick = {
                                runCatching {
                                    val md = downloads.toInt()
                                    require(md in 1..20) { "\u4efb\u52a1\u6570\u91cf\u8d85\u51fa\u5141\u8bb8\u8303\u56f4" }
                                    prefs.edit().putInt("max-downloads", md).apply()
                                    TorrentTasks.schedule()
                                    message = "\u78c1\u64ad\u8bbe\u7f6e\u5df2\u4fdd\u5b58"
                                }.onFailure { message = "\u4fdd\u5b58\u5931\u8d25\uff1a${it.localizedMessage}" }
                            }, modifier = Modifier.fillMaxWidth()) { Text("\u4fdd\u5b58\u78c1\u64ad\u8bbe\u7f6e") }
                            Text(message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (showFontChooser) DeviceFileBrowserDialog(
                    title = "选择字体文件",
                    extensions = setOf("ttf", "otf"),
                    initialDirectory = java.io.File(fontPath),
                    navigationRoot = java.io.File(fontRoot),
                    onDismiss = { showFontChooser = false },
                    onSelected = { fontFile ->
                        if (importCustomFont(fontFile)) {
                            importedFontFace = "自定义"
                            showFontChooser = false
                        }
                    }
                )
            }
        }
        lifecycleScope.launch {
            (application as com.omniplayer.OmniPlayerApplication).awaitStorageBootstrap()
            TorrentTasks.initialize(this@SettingsActivity)
            TorrentTasks.migrateStorageRoots(this@SettingsActivity)
        }
    }

    override fun onResume() {
        super.onResume()
        PendingUpdateInstaller.resume(this)
        val hasAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        if (hasAccess && !hadAllFilesAccess) {
            lifecycleScope.launch {
                (application as com.omniplayer.OmniPlayerApplication).awaitStorageBootstrap()
                SettingsStore.resetFailedRootMoves()
                withContext(Dispatchers.IO) {
                    UserDataBackup.restoreIfNeeded(this@SettingsActivity)
                    SettingsStore.root(this@SettingsActivity, download = true)
                    SettingsStore.root(this@SettingsActivity, download = false)
                }
                TorrentTasks.initialize(this@SettingsActivity)
                TorrentTasks.migrateStorageRoots(this@SettingsActivity)
            }
        }
        hadAllFilesAccess = hasAccess
    }
}

@Composable
private fun SettingCategory(title: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Text(title, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), style = MaterialTheme.typography.titleSmall)
    }
}

private fun bytesForUpdate(value: Long): String = when {
    value >= 1024L * 1024 * 1024 -> "${"%.1f".format(value / (1024.0 * 1024 * 1024))} GB"
    value >= 1024L * 1024 -> "${"%.1f".format(value / (1024.0 * 1024))} MB"
    value >= 1024L -> "${"%.1f".format(value / 1024.0)} KB"
    else -> "$value B"
}
