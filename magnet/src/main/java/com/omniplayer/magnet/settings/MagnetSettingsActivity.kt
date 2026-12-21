package com.omniplayer.magnet.settings

import android.os.Bundle
import android.os.Build
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.omniplayer.core.*
import com.omniplayer.magnet.*
import com.omniplayer.core.ui.DeviceDirectoryBrowserDialog
import com.omniplayer.core.ui.FeatureCacheManagementCard
import com.omniplayer.core.ui.OmniActionButton
import com.omniplayer.core.ui.OmniLayout
import com.omniplayer.core.ui.OmniSettingsHeader
import com.omniplayer.core.ui.useDarkSystemBarIconsOnEdgeToEdge
import kotlinx.coroutines.launch

class MagnetSettingsActivity : ComponentActivity() {
    private var directorySelected: ((String) -> Unit)? = null
    private var hadAllFilesAccess = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useDarkSystemBarIconsOnEdgeToEdge()
        hadAllFilesAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        val appPrefs = SettingsStore.prefs(this)
        val magnetPrefs = MagnetSettingsStore.prefs(this)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF087F79))) {
                var download by remember { mutableStateOf(MagnetStoragePaths.root(this@MagnetSettingsActivity, true).absolutePath) }
                var maxDownloads by remember { mutableStateOf(SettingsStore.maxDownloads(this@MagnetSettingsActivity).toString()) }
                var providers by remember { mutableStateOf(SearchEngineStore.load(this@MagnetSettingsActivity)) }
                var selectedEngine by remember {
                    mutableStateOf(
                        magnetPrefs.getString("search-name", SearchEngineStore.defaultName(this@MagnetSettingsActivity))
                            ?: SearchEngineStore.defaultName(this@MagnetSettingsActivity)
                    )
                }
                var directoryMessage by remember { mutableStateOf("") }
                var showDirectoryPrompt by remember { mutableStateOf(false) }
                var showFolderChooser by remember { mutableStateOf(false) }
                var folderRoot by remember { mutableStateOf("") }
                var folderPath by remember { mutableStateOf(download) }
                val lifecycleOwner = LocalLifecycleOwner.current

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            providers = SearchEngineStore.load(this@MagnetSettingsActivity)
                            selectedEngine = magnetPrefs.getString("search-name", SearchEngineStore.defaultName(this@MagnetSettingsActivity))
                                ?: SearchEngineStore.defaultName(this@MagnetSettingsActivity)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()
                        .padding(horizontal = OmniLayout.pageHorizontalPadding, vertical = OmniLayout.pageVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(OmniLayout.contentSpacing)
                ) {
                    OmniSettingsHeader("磁播设置", onBack = { finish() }, backDescription = "返回磁播设置")
                    SearchEngineManagementPanel(
                        context = this@MagnetSettingsActivity,
                        engines = providers,
                        selectedName = selectedEngine,
                        onEnginesChanged = { providers = it },
                        onSelectionChanged = { engine ->
                            selectedEngine = engine.name
                            magnetPrefs.edit().putString("search-name", engine.name)
                                .putString("search-url", engine.homepage).apply()
                        },
                        modifier = Modifier.weight(1.2f).fillMaxWidth()
                    )
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(OmniLayout.contentSpacing)
                    ) {
                        Text("最大任务数（1–20）", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = maxDownloads,
                            onValueChange = { value ->
                                maxDownloads = value
                                value.toIntOrNull()?.takeIf { it in 1..20 }?.let { count ->
                                    appPrefs.edit().putInt("max-downloads", count).apply()
                                    TorrentTasks.schedule()
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.width(160.dp).heightIn(min = 56.dp).semantics {
                                contentDescription = "最大并发下载数"
                            }
                        )
                        Text("下载位置", style = MaterialTheme.typography.titleMedium)
                        Text(download, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        OmniActionButton(onClick = {
                            directorySelected = { path ->
                                val selected = SettingsStore.validateRoot(path)
                                download = selected.absolutePath
                                FeatureDownloadDirectories.setPath(this@MagnetSettingsActivity, "magnet", selected.absolutePath)
                                magnetPrefs.edit().putString("download-path", selected.absolutePath).apply()
                                TorrentTasks.schedule()
                                directoryMessage = "已选择下载文件夹"
                            }
                            folderRoot = android.os.Environment.getExternalStorageDirectory().canonicalPath
                            val current = java.io.File(download).let { if (it.isDirectory) it.canonicalPath else folderRoot }
                            folderPath = if (current == folderRoot || current.startsWith(folderRoot + java.io.File.separator)) current else folderRoot
                            showDirectoryPrompt = true
                        }, modifier = Modifier.fillMaxWidth()) { Text("选择下载文件夹") }
                        Text(directoryMessage, style = MaterialTheme.typography.bodySmall)
                        FeatureCacheManagementCard("magnet")
                    }
                }

                if (showDirectoryPrompt) AlertDialog(
                    onDismissRequest = { showDirectoryPrompt = false; directorySelected = null },
                    title = { Text("选择存储文件夹") },
                    text = { Text("使用应用内文件夹选择器。可按“返回上级”浏览，也可随时取消，不会修改当前下载位置。") },
                    confirmButton = { TextButton(onClick = { showDirectoryPrompt = false; showFolderChooser = true }) { Text("开始浏览") } },
                    dismissButton = { TextButton(onClick = { showDirectoryPrompt = false; directorySelected = null }) { Text("取消并返回") } }
                )
                if (showFolderChooser) DeviceDirectoryBrowserDialog(
                    title = "选择下载文件夹",
                    initialDirectory = java.io.File(folderPath),
                    navigationRoot = java.io.File(folderRoot),
                    onDismiss = { showFolderChooser = false; directorySelected = null },
                    onSelected = { selected ->
                        runCatching { SettingsStore.validateRoot(selected.absolutePath) }
                            .onSuccess { directorySelected?.invoke(it.absolutePath); directorySelected = null; showFolderChooser = false }
                            .onFailure { directoryMessage = "目录不可用：${it.localizedMessage}"; directorySelected = null; showFolderChooser = false }
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val hasAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        if (hasAccess && !hadAllFilesAccess) lifecycleScope.launch {
            (application as? com.omniplayer.core.AppStartupBarrier)?.awaitReady()
            MagnetFeatureRuntime.ensureInitialized(this@MagnetSettingsActivity)
            TorrentTasks.migrateStorageRoots(this@MagnetSettingsActivity)
        }
        hadAllFilesAccess = hasAccess
    }
}
