package com.omniplayer.live

import com.omniplayer.live.model.*

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.omniplayer.core.AppTheme
import com.omniplayer.core.ui.DeviceFileBrowserDialog
import com.omniplayer.core.ui.OmniActionButton
import com.omniplayer.core.ui.OmniManagedEntryCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IptvSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = iptvTeal)) {
                var entries by remember { mutableStateOf(mutableListOf<IptvSource>()) }
                var entriesLoaded by remember { mutableStateOf(false) }
                var optimizeChannelList by remember { mutableStateOf(true) }
                var message by remember { mutableStateOf("") }
                var showFileBrowser by remember { mutableStateOf(false) }
                var selectedSourceIndex by remember { mutableIntStateOf(-1) }
                var editingSourceIndex by remember { mutableIntStateOf(-1) }
                var creatingSource by remember { mutableStateOf(false) }
                var parsingFile by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()

                fun saveEntries(updated: List<IptvSource>): Boolean {
                    val valid = updated.filter { it.name.isNotBlank() && isValidSourceUrl(it.url) }
                    if (valid.size != updated.size || valid.isEmpty()) {
                        message = "每个直播源都需要名称和有效的 HTTP(S) 地址或本地文件"
                        return false
                    }
                    IptvStore.saveSources(this@IptvSettingsActivity, valid)
                    entries = valid.toMutableList()
                    message = "已保存 ${valid.size} 个直播源"
                    return true
                }

                fun dismissEditor() {
                    if (creatingSource && editingSourceIndex in entries.indices) {
                        entries = entries.toMutableList().also { it.removeAt(editingSourceIndex) }
                    }
                    editingSourceIndex = -1
                    selectedSourceIndex = -1
                    creatingSource = false
                }

                LaunchedEffect(Unit) {
                    entries = withContext(Dispatchers.IO) { IptvStore.sources(this@IptvSettingsActivity).toMutableList() }
                    optimizeChannelList = withContext(Dispatchers.IO) {
                        IptvStore.optimizeChannelListOnRefresh(this@IptvSettingsActivity)
                    }
                    entriesLoaded = true
                }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "返回") }
                        Text("直播设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    Text("配置多个 M3U / M3U8 播放列表。可编辑、删除或添加直播源。", style = MaterialTheme.typography.bodySmall)
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("刷新直播源时优化频道列表", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (optimizeChannelList) "检查启用和注释来源，按当前网络与 Media3 实播结果筛选。"
                                else "保留订阅中启用的频道，不做网络或播放器筛选。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = optimizeChannelList,
                            onCheckedChange = { enabled ->
                                optimizeChannelList = enabled
                                IptvStore.setOptimizeChannelListOnRefresh(this@IptvSettingsActivity, enabled)
                            },
                            enabled = entriesLoaded
                        )
                    }
                    Column(Modifier.weight(1f).padding(top = 6.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        entries.forEachIndexed { index, source ->
                            OmniManagedEntryCard(
                                title = source.name,
                                subtitle = source.url,
                                onEdit = { editingSourceIndex = index; selectedSourceIndex = index },
                                onDelete = {
                                    if (entries.size <= 1) message = "至少保留一个直播源"
                                    else {
                                        val updated = entries.toMutableList().also { it.removeAt(index) }
                                        saveEntries(updated)
                                        if (editingSourceIndex == index) dismissEditor()
                                    }
                                }
                            )
                        }
                    }
                    OmniActionButton(onClick = {
                        entries = (entries + IptvSource("新直播源", "https://")).toMutableList()
                        editingSourceIndex = entries.lastIndex
                        selectedSourceIndex = entries.lastIndex
                        creatingSource = true
                    }, modifier = Modifier.fillMaxWidth(), enabled = entriesLoaded && !parsingFile) { Text("添加直播源") }
                    Text(message, Modifier.padding(top = 8.dp))
                }
                if (editingSourceIndex in entries.indices) {
                    val index = editingSourceIndex
                    var sourceName by remember(index) { mutableStateOf(entries[index].name) }
                    var sourceUrl by remember(index) { mutableStateOf(entries[index].url) }
                    AlertDialog(
                        onDismissRequest = { dismissEditor() },
                        title = { Text("编辑直播源") },
                        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(sourceName, { sourceName = it }, label = { Text("直播源名称") }, singleLine = true)
                            OutlinedTextField(sourceUrl, { sourceUrl = it }, label = { Text("M3U / M3U8 地址") }, minLines = 2)
                            OmniActionButton(onClick = { editingSourceIndex = -1; selectedSourceIndex = index; showFileBrowser = true }, modifier = Modifier.fillMaxWidth(), enabled = !parsingFile) { Text("选择手机中的 M3U 文件") }
                        } },
                        confirmButton = { TextButton(onClick = {
                            val updated = entries.toMutableList().also { it[index] = IptvSource(sourceName.trim(), sourceUrl.trim()) }
                            if (saveEntries(updated)) {
                                editingSourceIndex = -1
                                selectedSourceIndex = -1
                                creatingSource = false
                            }
                        }, enabled = sourceName.isNotBlank() && !parsingFile) { Text("保存") } },
                        dismissButton = { TextButton(onClick = { dismissEditor() }) { Text("取消") } }
                    )
                }
                if (showFileBrowser) DeviceFileBrowserDialog(
                    title = "选择 M3U 文件",
                    extensions = setOf("m3u", "m3u8"),
                    initialDirectory = android.os.Environment.getExternalStorageDirectory(),
                    onDismiss = { showFileBrowser = false; selectedSourceIndex = -1 },
                    onSelected = { picked ->
                        val targetIndex = selectedSourceIndex
                        parsingFile = true
                        scope.launch {
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    val body = IptvPlaylistRepository.fetch(picked.absolutePath)
                                    IptvStore.parseM3u(body, picked.name)
                                }
                            }
                            parsingFile = false
                            result.onSuccess { channels ->
                                if (channels.isEmpty()) message = "未解析到有效频道，请检查 M3U 文件内容"
                                else if (targetIndex in entries.indices) {
                                    val updated = entries.toMutableList().also { rows -> rows[targetIndex] = rows[targetIndex].copy(url = picked.absolutePath) }
                                    if (saveEntries(updated)) {
                                        showFileBrowser = false
                                        editingSourceIndex = -1
                                        selectedSourceIndex = -1
                                        creatingSource = false
                                        message = "已解析 ${channels.size} 个频道，已保存 ${picked.absolutePath}"
                                    }
                                } else message = "直播源已变化，请重新选择要导入的直播源"
                            }.onFailure { message = "解析失败：${it.localizedMessage ?: "无法读取 M3U 文件"}" }
                        }
                    }
                )
            }
        }
    }

    private fun isValidSourceUrl(value: String): Boolean {
        val url = value.trim()
        return when {
            url.startsWith("http://", true) || url.startsWith("https://", true) ->
                runCatching { java.net.URL(url).host.isNotBlank() }.getOrDefault(false)
            url.startsWith("file:", true) -> runCatching { java.io.File(java.net.URI(url)).isFile }.getOrDefault(false)
            !url.contains("://") -> java.io.File(url).isFile
            else -> false
        }
    }
}
