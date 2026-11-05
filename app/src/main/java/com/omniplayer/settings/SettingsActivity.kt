package com.omniplayer.settings
import com.omniplayer.core.*
import com.omniplayer.live.*
import com.omniplayer.magnet.*
import com.omniplayer.network.NetworkSettingsActivity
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

    private fun chooseStorageDirectory(onSelected: (String) -> Unit, confirmPicker: () -> Unit) {
        directorySelected = onSelected
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            android.widget.Toast.makeText(this, "为让 BT 引擎写入所选目录，请在系统页面允许 OmniPlayer 管理文件；返回后再点一次选择目录。", android.widget.Toast.LENGTH_LONG).show()
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            runCatching { startActivity(intent) }.onFailure {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
            return
        }
        confirmPicker()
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
                var section by remember { mutableStateOf(entrySection) }
                BackHandler(enabled = section != entrySection) { section = "menu" }
                var download by remember { mutableStateOf(SettingsStore.root(this, true).absolutePath) }
                var downloads by remember { mutableStateOf(SettingsStore.maxDownloads(this).toString()) }
                var providers by remember { mutableStateOf(SearchEngineStore.load(this)) }
                var customName by remember { mutableStateOf(prefs.getString("custom-name", "自定义搜索") ?: "自定义搜索") }
                var customUrl by remember { mutableStateOf(prefs.getString("custom-url", "") ?: "") }
                var engine by remember { mutableStateOf(prefs.getString("search-name", SearchEngineStore.defaultName()) ?: SearchEngineStore.defaultName()) }
                var message by remember { mutableStateOf("") }
                var directoryMessage by remember { mutableStateOf("") }
                var showDirectoryPickerPrompt by remember { mutableStateOf(false) }
                var showFolderChooser by remember { mutableStateOf(false) }
                var folderTarget by remember { mutableStateOf("下载") }
                var folderRoot by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var folderPath by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var showFontChooser by remember { mutableStateOf(false) }
                var fontRoot by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var fontPath by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var importedFontFace by remember { mutableStateOf<String?>(null) }
                BackHandler(enabled = showFolderChooser) {
                    val current = java.io.File(folderPath).canonicalFile
                    val root = java.io.File(folderRoot).canonicalFile
                    val parent = current.parentFile
                    if (current != root && parent != null && parent.path.startsWith(root.path)) folderPath = parent.absolutePath else showFolderChooser = false
                }
                BackHandler(enabled = showFontChooser) {
                    val current = java.io.File(fontPath).canonicalFile
                    val root = java.io.File(fontRoot).canonicalFile
                    val parent = current.parentFile
                    if (current != root && parent != null && parent.path.startsWith(root.path)) fontPath = parent.absolutePath else showFontChooser = false
                }
                var updateDownloadPercent by remember { mutableStateOf<Int?>(null) }
                var updateDownloadDetail by remember { mutableStateOf("") }
                var deferInstallPrompt by remember { mutableStateOf(false) }
                var menu by remember { mutableStateOf(false) }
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
                        "menu" -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SettingCategory("直播设置", "直播源管理", onClick = { startActivity(Intent(this@SettingsActivity, IptvSettingsActivity::class.java)) })
                            SettingCategory("磁播设置", "存储位置 · 搜索源 · 并发任务", onClick = { section = "magnet" })
                            SettingCategory("网络播放设置", "视频网站 · 下载目录", onClick = { startActivity(Intent(this@SettingsActivity, NetworkSettingsActivity::class.java)) })
                            SettingCategory("通用设置", "字体 · 背景颜色", onClick = { section = "general" })
                            SettingCategory("软件说明", "版本与更新时间", onClick = { section = "about" })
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
                                    val result = runCatching { withContext(Dispatchers.IO) { AppUpdater.latest(this@SettingsActivity) } }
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
                            Text("电视直播与磁力播放工具", style = MaterialTheme.typography.bodyMedium)
                        }
                        "magnet" -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("存储位置", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(download, { download = it }, label = { Text("下载目录（绝对路径）") }, singleLine = true, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "下载目录输入框" })
                            OutlinedButton(onClick = { folderTarget = "下载"; folderPath = download; chooseStorageDirectory({ download = it; directoryMessage = "已选择下载目录" }) { showDirectoryPickerPrompt = true } }, modifier = Modifier.fillMaxWidth()) { Text("选择下载目录…") }
                            Text(directoryMessage, style = MaterialTheme.typography.bodySmall)
                            if (showDirectoryPickerPrompt) AlertDialog(
                                onDismissRequest = { showDirectoryPickerPrompt = false; directorySelected = null },
                                title = { Text("选择存储文件夹") },
                                text = { Text("使用应用内文件夹选择器。可按“返回上级”浏览，也可随时取消，不会修改当前路径。") },
                                confirmButton = { TextButton(onClick = { showDirectoryPickerPrompt = false; folderRoot = Environment.getExternalStorageDirectory().canonicalPath; val current = java.io.File(folderPath).let { if (it.isDirectory) it.canonicalPath else folderRoot }; folderPath = if (current == folderRoot || current.startsWith(folderRoot + java.io.File.separator)) current else folderRoot; showFolderChooser = true }) { Text("开始浏览") } },
                                dismissButton = { TextButton(onClick = { showDirectoryPickerPrompt = false; directorySelected = null }) { Text("取消并返回") } }
                            )
                            if (showFolderChooser) {
                                val currentDir = java.io.File(folderPath)
                                val rootDir = java.io.File(folderRoot).canonicalFile
                                val canonicalDir = runCatching { currentDir.canonicalFile }.getOrDefault(rootDir)
                                val parentDir = canonicalDir.parentFile
                                val canGoUp = canonicalDir != rootDir && parentDir != null && parentDir.path.startsWith(rootDir.path)
                                val directories = remember(folderPath, showFolderChooser) { currentDir.listFiles().orEmpty().filter { it.isDirectory && it.canRead() && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() } }
                                Dialog(onDismissRequest = { showFolderChooser = false; directorySelected = null }) {
                                    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
                                        Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).padding(16.dp)) {
                                            Text("选择${folderTarget}文件夹", style = MaterialTheme.typography.titleLarge)
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                TextButton(enabled = canGoUp, onClick = { folderPath = parentDir!!.absolutePath }) { Text("‹ 返回上级") }
                                                TextButton(onClick = { showFolderChooser = false; directorySelected = null }) { Text("取消") }
                                            }
                                            Text(folderPath, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                                                items(directories, key = { it.absolutePath }) { directory ->
                                                    TextButton(onClick = { folderPath = directory.absolutePath }, modifier = Modifier.fillMaxWidth()) {
                                                        Text("📁 ${directory.name}", modifier = Modifier.fillMaxWidth(), maxLines = 1)
                                                    }
                                                }
                                            }
                                            Button(onClick = {
                                                runCatching { SettingsStore.validateRoot(folderPath) }
                                                    .onSuccess { directorySelected?.invoke(it.absolutePath); directorySelected = null; showFolderChooser = false }
                                                    .onFailure { directoryMessage = "目录不可用：${it.localizedMessage}"; directorySelected = null; showFolderChooser = false }
                                            }, modifier = Modifier.fillMaxWidth()) { Text("选择此文件夹") }
                                        }
                                    }
                                }
                            }
                            Text("最大任务数", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(downloads, { downloads = it }, label = { Text("最大同时下载数量（1–8）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Text("默认搜索引擎", style = MaterialTheme.typography.titleMedium)
                            Box {
                                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("默认搜索引擎：$engine") }
                                DropdownMenu(menu, { menu = false }) {
                                    providers.forEach { provider -> DropdownMenuItem(text = { Text(provider.name) }, onClick = { engine = provider.name; menu = false }) }
                                }
                            }
                            OutlinedButton(onClick = { startActivity(Intent(this@SettingsActivity, SearchEngineSettingsActivity::class.java)) }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("编辑 / 删除搜索引擎（${providers.size}/10）") }
                            Button(onClick = {
                                runCatching {
                                    val d = SettingsStore.validateRoot(download)
                                    val md = downloads.toInt()
                                    require(md in 1..8) { "任务数量超出允许范围" }
                                    val provider = providers.firstOrNull { it.name == engine } ?: error("请选择有效的搜索引擎")
                                    prefs.edit().putString("download-path", d.absolutePath)
                                        .putInt("max-downloads", md)
                                        .putString("search-name", provider.name).putString("search-url", provider.homepage).apply()
                                    TorrentTasks.schedule()
                                    message = "磁播设置已保存"
                                }.onFailure { message = "保存失败：${it.localizedMessage}" }
                            }, modifier = Modifier.fillMaxWidth().height(54.dp)) { Text("保存磁播设置") }
                            Text(message)
                        }
                    }
                }
                if (showFontChooser) {
                    val root = java.io.File(fontRoot).canonicalFile
                    val current = runCatching { java.io.File(fontPath).canonicalFile }.getOrDefault(root)
                    val parent = current.parentFile
                    val canGoUp = current != root && parent != null && parent.path.startsWith(root.path)
                    val entries = remember(fontPath, showFontChooser) { current.listFiles().orEmpty().filter { it.canRead() && !it.name.startsWith(".") }.sortedWith(compareBy<java.io.File> { !it.isDirectory }.thenBy { it.name.lowercase() }) }
                    Dialog(onDismissRequest = { showFontChooser = false }) {
                        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(16.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { if (canGoUp) fontPath = parent!!.absolutePath else showFontChooser = false }) {
                                        Icon(Icons.Default.ArrowBack, if (canGoUp) "返回上级文件夹" else "返回字体设置")
                                    }
                                    Text("选择字体文件", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { showFontChooser = false }) { Text("取消") }
                                }
                                Text(current.absolutePath, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                                    items(entries, key = { it.absolutePath }) { entry ->
                                        val fontFile = entry.isFile && entry.extension.lowercase() in setOf("ttf", "otf")
                                        if (entry.isDirectory || fontFile) TextButton(onClick = {
                                            if (entry.isDirectory) fontPath = entry.absolutePath
                                            else if (importCustomFont(entry)) { importedFontFace = "自定义"; showFontChooser = false }
                                        }, modifier = Modifier.fillMaxWidth()) {
                                            Text(if (entry.isDirectory) "📁 ${entry.name}" else "Aa  ${entry.name}", modifier = Modifier.fillMaxWidth(), maxLines = 1)
                                        }
                                    }
                                }
                                Text("仅显示 TTF / OTF 字体文件。", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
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
private fun SettingCategory(title: String, summary: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(summary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun bytesForUpdate(value: Long): String = when {
    value >= 1024L * 1024 * 1024 -> "${"%.1f".format(value / (1024.0 * 1024 * 1024))} GB"
    value >= 1024L * 1024 -> "${"%.1f".format(value / (1024.0 * 1024))} MB"
    value >= 1024L -> "${"%.1f".format(value / 1024.0)} KB"
    else -> "$value B"
}
