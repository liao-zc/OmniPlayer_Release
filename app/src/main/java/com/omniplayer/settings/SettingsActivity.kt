package com.omniplayer.settings

import com.omniplayer.core.ui.FeatureCacheManagementCard
import com.omniplayer.core.ui.OmniSettingsHeader
import com.omniplayer.core.ui.OmniLayout
import com.omniplayer.core.ui.useDarkSystemBarIconsOnEdgeToEdge

import com.omniplayer.core.ui.DeviceFileBrowserDialog
import com.omniplayer.core.*
import com.omniplayer.live.*
import com.omniplayer.magnet.settings.MagnetSettingsActivity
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : ComponentActivity() {
    private var attemptedPendingUpdate = false
    private var hadAllFilesAccess = false

    private fun importCustomFont(source: java.io.File): Boolean {
        val result = runCatching {
            require(source.extension.lowercase() in setOf("ttf", "otf")) { "请选择 TTF 或 OTF 字体文件" }
            require(source.length() in 1..(40L * 1024 * 1024)) { "字体文件为空或超过 40 MB" }
            val temp = java.io.File(filesDir, "font-import.tmp")
            source.inputStream().use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            android.graphics.Typeface.createFromFile(temp)
            val target = java.io.File(filesDir, "custom-font.ttf")
            if (target.exists()) check(target.delete()) { "无法替换旧字体文件" }
            check(temp.renameTo(target)) { "无法保存字体文件" }
            SettingsStore.prefs(this).edit().putString("font-face", "自定义").apply()
        }.onFailure { android.widget.Toast.makeText(this, "字体导入失败：${it.localizedMessage}", android.widget.Toast.LENGTH_LONG).show() }
        return result.isSuccess
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useDarkSystemBarIconsOnEdgeToEdge()
        if (intent.getStringExtra("section") == "magnet") {
            startActivity(Intent(this, MagnetSettingsActivity::class.java))
            finish()
            return
        }
        hadAllFilesAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        val prefs = SettingsStore.prefs(this)
        val settingsSections = SettingsCatalog.sections(this)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF087F79))) {
                var updateRelease by remember { mutableStateOf<AppUpdater.Release?>(null) }
                var updateStatus by remember { mutableStateOf("") }
                var checkingUpdate by remember { mutableStateOf(false) }
                var autoUpdate by remember { mutableStateOf(prefs.getBoolean("auto-update-check", SettingsCatalog.defaultBoolean(this@SettingsActivity, "autoUpdateCheck", true))) }
                val updateScope = rememberCoroutineScope()
                val entrySection = intent.getStringExtra("section") ?: "menu"
                // 旋转屏幕会重建 Activity，必须用 rememberSaveable 保留当前分类，
                // 否则会退回到入口菜单。
                var section by rememberSaveable { mutableStateOf(entrySection) }
                BackHandler(enabled = section != entrySection) { section = "menu" }
                var showFontChooser by remember { mutableStateOf(false) }
                var fontRoot by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var fontPath by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var importedFontFace by remember { mutableStateOf<String?>(null) }
                var updateDownloadPercent by remember { mutableStateOf<Int?>(null) }
                var updateDownloadDetail by remember { mutableStateOf("") }
                var updateDownloadSpeed by remember { mutableLongStateOf(0L) }
                var updateRemainingSeconds by remember { mutableStateOf<Long?>(null) }
                var lastUpdateSampleAt by remember { mutableLongStateOf(0L) }
                var lastUpdateSampleBytes by remember { mutableLongStateOf(0L) }
                var deferInstallPrompt by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    while (true) {
                        val state = prefs.getString("update-state", "") ?: ""
                        val downloaded = prefs.getLong("update-bytes", 0L)
                        val total = prefs.getLong("update-total", 0L)
                        val sampleAt = android.os.SystemClock.elapsedRealtime()
                        if (state == "downloading") {
                            val sampleInterval = sampleAt - lastUpdateSampleAt
                            if (lastUpdateSampleAt > 0L && sampleInterval > 0L) {
                                updateDownloadSpeed = ((downloaded - lastUpdateSampleBytes).coerceAtLeast(0L) * 1_000L) / sampleInterval
                            }
                            lastUpdateSampleAt = sampleAt
                            lastUpdateSampleBytes = downloaded
                            updateRemainingSeconds = if (total > downloaded && updateDownloadSpeed > 0L) {
                                kotlin.math.ceil((total - downloaded).toDouble() / updateDownloadSpeed).toLong()
                            } else null
                        } else {
                            updateDownloadSpeed = 0L
                            updateRemainingSeconds = null
                            lastUpdateSampleAt = 0L
                            lastUpdateSampleBytes = downloaded
                        }
                        updateDownloadPercent = when { state == "ready" -> 100; total > 0 -> (downloaded * 100 / total).toInt().coerceIn(0, 99); else -> null }
                        updateDownloadDetail = when (state) {
                            "downloading" -> {
                                val totalText = if (total > 0L) bytesForUpdate(total) else "计算大小中"
                                val percentText = if (total > 0L) "${updateDownloadPercent ?: 0}%" else "计算中"
                                val remainingText = updateRemainingSeconds?.let(::formatRemainingTime) ?: "计算中"
                                "${bytesForUpdate(downloaded)} / $totalText - ${bytesForUpdate(updateDownloadSpeed)}/s - $percentText - 剩余 $remainingText"
                            }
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

                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()
                        .padding(horizontal = OmniLayout.pageHorizontalPadding, vertical = OmniLayout.pageVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(OmniLayout.contentSpacing)
                ) {
                    OmniSettingsHeader(
                        title = when (section) { "general" -> "通用设置"; "about" -> "软件说明"; else -> "设置" },
                        onBack = { if (section == entrySection) finish() else section = "menu" },
                        backDescription = if (section == entrySection) "返回" else "返回设置分类"
                    )
                    when (section) {
                        "menu" -> Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(OmniLayout.contentSpacing)
                        ) {
                            settingsSections.forEach { item ->
                                val icon = when (item.icon) {
                                    "live" -> Icons.Default.Tv
                                    "network" -> Icons.Default.Language
                                    "movie" -> Icons.Default.Movie
                                    "general" -> Icons.Default.Tune
                                    "about" -> Icons.Default.Info
                                    else -> null
                                }
                                val accent = when (item.id) {
                                    "live" -> Color(0xFF087F79)
                                    "magnet" -> Color(0xFF7B61A8)
                                    "network" -> Color(0xFF2878A8)
                                    "movie" -> Color(0xFFB46B2A)
                                    else -> Color(0xFF526475)
                                }
                                val description = when (item.id) {
                                    "live" -> "频道、直播源与收藏管理"
                                    "magnet" -> "搜索引擎、任务数量与保存位置"
                                    "network" -> "网络视频搜索与播放设置"
                                    "movie" -> "影视源与播放记录设置"
                                    "general" -> "字体、背景与通用选项"
                                    else -> "版本信息与更新管理"
                                }
                                SettingCategory(item.title, description, icon, accent, symbol = if (item.icon == "magnet") "🧲" else null) {
                                    when {
                                        item.id == "magnet" -> startActivity(Intent(this@SettingsActivity, MagnetSettingsActivity::class.java))
                                        item.route == "section" -> section = item.id
                                        else -> when (item.id) {
                                            "live" -> startActivity(Intent(this@SettingsActivity, IptvSettingsActivity::class.java))
                                            "network" -> startActivity(Intent(this@SettingsActivity, NetworkSettingsActivity::class.java))
                                            "movie" -> startActivity(Intent(this@SettingsActivity, MovieSettingsActivity::class.java))
                                        }
                                    }
                                }
                            }
                        }
                        "general" -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(OmniLayout.sectionSpacing)) {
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
                            FeatureCacheManagementCard()
                        }
                        "about" -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(OmniLayout.sectionSpacing)) {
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
                                        release?.let { AppUpdater.updateKnownAssetSize(this@SettingsActivity, it) }
                                        updateRelease = release
                                        updateStatus = if (release == null) "当前已是最新版本，或暂无可用更新。" else "发现版本 ${release.version}。"
                                    }.onFailure { updateStatus = "检查失败：${it.localizedMessage}" }
                                }
                            }, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text(if (checkingUpdate) "检查中…" else "立即检查更新") }
                            Text(updateStatus, style = MaterialTheme.typography.bodySmall)
                            if (updateDownloadDetail.isNotBlank()) {
                                Text(updateDownloadDetail, style = MaterialTheme.typography.bodySmall)
                                val progress = updateDownloadPercent
                                if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                else LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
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
    }

    override fun onResume() {
        super.onResume()
        PendingUpdateInstaller.resume(this)
        val hasAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        if (hasAccess && !hadAllFilesAccess) {
            lifecycleScope.launch {
                (application as com.omniplayer.core.AppStartupBarrier).awaitReady()
                withContext(Dispatchers.IO) {
                    UserDataBackup.restoreIfNeeded(this@SettingsActivity)
                }
            }
        }
        hadAllFilesAccess = hasAccess
    }
}

@Composable
private fun SettingCategory(
    title: String,
    subtitle: String,
    icon: ImageVector?,
    accent: Color,
    modifier: Modifier = Modifier,
    symbol: String? = null,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Card(
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = shape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp, pressedElevation = 0.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().height(78.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                Modifier.size(42.dp).background(accent.copy(alpha = 0.11f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (symbol != null) Text(symbol, fontSize = 19.sp)
                else icon?.let { Icon(it, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp)) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun bytesForUpdate(value: Long): String = when {
    value >= 1024L * 1024 * 1024 -> "${"%.1f".format(value / (1024.0 * 1024 * 1024))} GB"
    value >= 1024L * 1024 -> "${"%.1f".format(value / (1024.0 * 1024))} MB"
    value >= 1024L -> "${"%.1f".format(value / 1024.0)} KB"
    else -> "$value B"
}

private fun formatRemainingTime(seconds: Long): String {
    val hours = seconds / 3_600L
    val minutes = (seconds % 3_600L) / 60L
    val remainingSeconds = seconds % 60L
    return when {
        hours > 0L -> "${hours}小时${minutes}分"
        minutes > 0L -> "${minutes}分${remainingSeconds}秒"
        else -> "${remainingSeconds}秒"
    }
}
