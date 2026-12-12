package com.omniplayer.movie

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import com.omniplayer.core.ui.DeviceDirectoryBrowserDialog
import com.omniplayer.core.ui.OmniActionButton
import com.omniplayer.core.SettingsStore
import com.omniplayer.core.AppTheme
import android.os.Environment
import java.io.File
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class MovieSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79))) {
                var sources by remember { mutableStateOf(MovieSources.load(this@MovieSettingsActivity)) }
                var editing by remember { mutableStateOf<MovieSource?>(null) }
                var adding by remember { mutableStateOf(false) }
                var message by remember { mutableStateOf("") }
                var checkingIds by remember { mutableStateOf(emptySet<String>()) }
                var downloadPath by remember { mutableStateOf(MovieDownloadSettings.path(this@MovieSettingsActivity)) }
                var savedDownloadPath by remember { mutableStateOf(downloadPath) }
                var showDirectoryPickerPrompt by remember { mutableStateOf(false) }
                var showFolderChooser by remember { mutableStateOf(false) }
                var folderRoot by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                val scope = rememberCoroutineScope()

                Column(
                    Modifier.fillMaxSize().background(Color(0xFFF3F7F8)).safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "返回") }
                        Text("影播设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        item(key = "movie-source-heading") {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("接口源", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                IconButton(
                                    enabled = checkingIds.isEmpty() && sources.isNotEmpty(),
                                    onClick = {
                                        val selectedSources = sources
                                        checkingIds = selectedSources.map { it.id }.toSet()
                                        scope.launch {
                                            val outcomes = withContext(Dispatchers.IO) {
                                                val limit = Semaphore(4)
                                                coroutineScope {
                                                    selectedSources.map { source -> async {
                                                        limit.withPermit {
                                                            val result = runCatching { MovieCatalog.checkSource(source, this@MovieSettingsActivity) }
                                                                .getOrElse { MovieSourceCheckResult(false, it.localizedMessage ?: "接口检查失败") }
                                                            source.id to result
                                                        }
                                                    } }.awaitAll()
                                                }
                                            }
                                            val byId = outcomes.toMap()
                                            sources = sources.map { source ->
                                                val result = byId[source.id] ?: return@map source
                                                source.copy(available = result.available, checkMessage = result.message)
                                            }
                                            MovieSources.save(this@MovieSettingsActivity, sources)
                                            checkingIds = emptySet()
                                        }
                                    }
                                ) { Icon(Icons.Default.Refresh, contentDescription = "刷新所有接口源") }
                            }
                        }
                        items(sources, key = { it.id }) { source ->
                            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Switch(source.enabled, { enabled ->
                                        sources = sources.map { if (it.id == source.id) it.copy(enabled = enabled) else it }
                                        MovieSources.save(this@MovieSettingsActivity, sources)
                                    }, modifier = Modifier.padding(end = 2.dp))
                                    Column(Modifier.weight(1f)) {
                                        val textColor = if (source.available == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                        Text(source.name, style = MaterialTheme.typography.titleSmall, color = textColor, maxLines = 1)
                                        Text(source.url, style = MaterialTheme.typography.bodySmall, maxLines = 1, color = textColor)
                                        if (source.checkMessage.isNotBlank()) {
                                            Text(
                                                source.checkMessage,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (source.available == false) MaterialTheme.colorScheme.error else Color(0xFF087F79),
                                                maxLines = 2
                                            )
                                        }
                                    }
                                    IconButton(
                                        enabled = source.id !in checkingIds,
                                        onClick = {
                                            checkingIds = checkingIds + source.id
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) {
                                                    runCatching { MovieCatalog.checkSource(source, this@MovieSettingsActivity) }
                                                        .getOrElse { MovieSourceCheckResult(false, it.localizedMessage ?: "接口检查失败") }
                                                }
                                                sources = sources.map { row ->
                                                    if (row.id == source.id) row.copy(available = result.available, checkMessage = result.message) else row
                                                }
                                                MovieSources.save(this@MovieSettingsActivity, sources)
                                                checkingIds = checkingIds - source.id
                                            }
                                        }
                                    ) { Icon(
                                        imageVector = when { source.id in checkingIds -> Icons.Default.Refresh; source.available == true -> Icons.Default.CheckCircle; source.available == false -> Icons.Default.Error; else -> Icons.Default.Refresh },
                                        contentDescription = if (source.id in checkingIds) "\u68c0\u67e5\u4e2d" else "\u68c0\u67e5\u63a5\u53e3",
                                        tint = if (source.available == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                    ) }
                                    IconButton(onClick = { editing = source }) { Icon(Icons.Default.Edit, "编辑 ${source.name}") }
                                    IconButton(onClick = {
                                        sources = sources.filterNot { it.id == source.id }
                                        MovieSources.save(this@MovieSettingsActivity, sources)
                                    }) { Icon(Icons.Default.Delete, "删除 ${source.name}") }
                                }
                            }
                        }
                        item(key = "movie-add-source") {
                            OmniActionButton(
                                onClick = { adding = true },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("\u6dfb\u52a0\u63a5\u53e3\u6e90") }
                        }
                    }
                    Text("\u4e0b\u8f7d\u4f4d\u7f6e", style = MaterialTheme.typography.titleMedium)
                    Text(downloadPath, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    OmniActionButton(onClick = {
                        folderRoot = Environment.getExternalStorageDirectory().canonicalPath
                        val current = File(downloadPath).let { if (it.isDirectory) it.canonicalPath else folderRoot }
                        downloadPath = if (current == folderRoot || current.startsWith(folderRoot + File.separator)) current else folderRoot
                        showDirectoryPickerPrompt = true
                    }, modifier = Modifier.fillMaxWidth()) { Text("\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939") }
                    if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
                }
                if (showDirectoryPickerPrompt) AlertDialog(
                    onDismissRequest = { showDirectoryPickerPrompt = false },
                    title = { Text("\u9009\u62e9\u5b58\u50a8\u6587\u4ef6\u5939") },
                    text = { Text("\u4f7f\u7528\u5e94\u7528\u5185\u6587\u4ef6\u5939\u9009\u62e9\u5668\u3002\u53ef\u6309\u201c\u8fd4\u56de\u4e0a\u7ea7\u201d\u6d4f\u89c8\uff0c\u4e5f\u53ef\u968f\u65f6\u53d6\u6d88\uff0c\u4e0d\u4f1a\u4fee\u6539\u5f53\u524d\u4e0b\u8f7d\u4f4d\u7f6e\u3002") },
                    confirmButton = { TextButton(onClick = {
                        showDirectoryPickerPrompt = false
                        showFolderChooser = true
                    }) { Text("\u5f00\u59cb\u6d4f\u89c8") } },
                    dismissButton = { TextButton(onClick = { showDirectoryPickerPrompt = false }) { Text("\u53d6\u6d88\u5e76\u8fd4\u56de") } }
                )
                if (showFolderChooser) DeviceDirectoryBrowserDialog(
                    title = "\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939",
                    initialDirectory = File(downloadPath),
                    navigationRoot = File(folderRoot),
                    onDismiss = { downloadPath = savedDownloadPath; showFolderChooser = false },
                    onSelected = { selected ->
                        runCatching { SettingsStore.validateRoot(selected.absolutePath) }
                            .onSuccess {
                                MovieDownloadSettings.setPath(this@MovieSettingsActivity, it.absolutePath)
                                downloadPath = it.canonicalPath
                                savedDownloadPath = it.canonicalPath
                                showFolderChooser = false
                            }
                            .onFailure { message = "\u76ee\u5f55\u4e0d\u53ef\u7528\uff1a${it.localizedMessage}" }
                    }
                )
                if (adding || editing != null) {
                    val original = editing
                    SourceDialog(original, { adding = false; editing = null }) { name, url ->
                        runCatching {
                            require(name.isNotBlank()) { "接口源名称不能为空" }
                            require(url.startsWith("http://", true) || url.startsWith("https://", true)) { "地址必须使用 HTTP 或 HTTPS" }
                            val id = original?.id ?: "custom-${System.currentTimeMillis()}"
                            val updated = MovieSource(id, name.trim(), url.trim())
                            sources = if (original == null) sources + updated else sources.map { if (it.id == id) updated else it }
                            MovieSources.save(this@MovieSettingsActivity, sources)
                            adding = false
                            editing = null
                            message = ""
                        }.onFailure { message = it.message ?: "保存失败" }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceDialog(initial: MovieSource?, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember(initial) { mutableStateOf(initial?.url.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加接口源" else "编辑接口源") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("接口或 CMS API 地址") }, minLines = 2)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, url) }, enabled = name.isNotBlank() && url.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}


private object MovieDownloadSettings {
    fun path(context: android.content.Context): String = com.omniplayer.core.FeatureDownloadDirectories.path(context, "movie")

    fun setPath(context: android.content.Context, value: String) {
        com.omniplayer.core.FeatureDownloadDirectories.setPath(context, "movie", value)
    }
}
