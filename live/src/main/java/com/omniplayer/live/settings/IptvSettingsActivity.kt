package com.omniplayer.live

import com.omniplayer.core.AppTheme
import com.omniplayer.core.ui.DeviceFileBrowserDialog
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IptvSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = iptvTeal)) {
                var entries by remember { mutableStateOf(IptvStore.sources(this).toMutableList()) }
                var message by remember { mutableStateOf("") }
                var showFileBrowser by remember { mutableStateOf(false) }
                var selectedSourceIndex by remember { mutableIntStateOf(-1) }
                var parsingFile by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "返回") }
                        Text("直播设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    Text("配置多个 M3U / M3U8 播放列表。默认源可直接编辑；保存后在直播页切换来源。", style = MaterialTheme.typography.bodySmall)
                    Column(Modifier.weight(1f).padding(top = 6.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        entries.forEachIndexed { index, source ->
                            Card(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, Color.Black)) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(source.name, { value -> entries = entries.toMutableList().also { it[index] = it[index].copy(name = value) } }, Modifier.fillMaxWidth(), label = { Text("直播源名称") }, singleLine = true)
                                    OutlinedTextField(source.url, { value -> entries = entries.toMutableList().also { it[index] = it[index].copy(url = value) } }, Modifier.fillMaxWidth(), label = { Text("M3U / M3U8 地址") })
                                    OutlinedButton(onClick = { selectedSourceIndex = index; showFileBrowser = true }, modifier = Modifier.fillMaxWidth().height(52.dp), enabled = !parsingFile) { Text("选择手机中的 M3U 文件") }
                                    if (entries.size > 1) TextButton(onClick = { entries = entries.toMutableList().also { it.removeAt(index) } }) { Text("删除此直播源") }
                                }
                            }
                        }
                    }
                    FilledTonalButton(onClick = { entries = (entries + IptvSource("新直播源", "https://")).toMutableList() }, modifier = Modifier.fillMaxWidth().height(44.dp), enabled = !parsingFile, colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xFFDCEFEB), contentColor = iptvTeal)) { Text("添加直播源") }
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = {
                        val valid = entries.filter { it.name.isNotBlank() && (it.url.startsWith("https://", true) || it.url.startsWith("http://", true) || it.url.startsWith("file:", true) || (!it.url.contains("://") && java.io.File(it.url).isFile)) }
                        if (valid.isEmpty()) message = "至少需要一个有效的 HTTP(S) 或本地文件直播源"
                        else { IptvStore.saveSources(this@IptvSettingsActivity, valid); message = "已保存 ${valid.size} 个直播源" }
                    }, modifier = Modifier.fillMaxWidth().height(44.dp), enabled = !parsingFile, colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xFFDCEFEB), contentColor = iptvTeal)) { Text("保存直播源") }
                    Text(message, Modifier.padding(top = 8.dp))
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
                                if (channels.isEmpty()) {
                                    message = "未解析到有效频道，请检查 M3U 文件内容"
                                } else if (targetIndex in entries.indices) {
                                    entries = entries.toMutableList().also { rows -> rows[targetIndex] = rows[targetIndex].copy(url = picked.absolutePath) }
                                    showFileBrowser = false
                                    selectedSourceIndex = -1
                                    message = "已解析 ${channels.size} 个频道，地址已设为 ${picked.absolutePath}"
                                } else {
                                    message = "直播源已变化，请重新选择要导入的直播源"
                                }
                            }.onFailure { message = "解析失败：${it.localizedMessage ?: "无法读取 M3U 文件"}" }
                        }
                    }
                )
            }
        }
    }
}
