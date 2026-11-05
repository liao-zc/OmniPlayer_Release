package com.omniplayer.live

import com.omniplayer.core.AppTheme
import com.omniplayer.core.ui.DeviceFileBrowserDialog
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
import androidx.compose.ui.unit.dp
import java.io.File

class IptvSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = iptvTeal)) {
                var entries by remember { mutableStateOf(IptvStore.sources(this).toMutableList()) }
                var message by remember { mutableStateOf("") }
                var showFileBrowser by remember { mutableStateOf(false) }
                var selectedSourceIndex by remember { mutableIntStateOf(-1) }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "返回") }
                        Text("\u76f4\u64ad\u8bbe\u7f6e", style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        Spacer(Modifier.width(48.dp))
                    }
                    Text("配置多个 M3U / M3U8 播放列表。默认源可直接编辑；保存后在直播页切换来源。", style = MaterialTheme.typography.bodySmall)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        entries.forEachIndexed { index, source ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(source.name, { value -> entries = entries.toMutableList().also { it[index] = it[index].copy(name = value) } }, Modifier.fillMaxWidth(), label = { Text("直播源名称") }, singleLine = true)
                                    OutlinedTextField(source.url, { value -> entries = entries.toMutableList().also { it[index] = it[index].copy(url = value) } }, Modifier.fillMaxWidth(), label = { Text("M3U / M3U8 地址") })
                                    OutlinedButton(onClick = { selectedSourceIndex = index; showFileBrowser = true }, modifier = Modifier.fillMaxWidth()) { Text("选择手机中的 M3U 文件") }
                                    if (entries.size > 1) TextButton(onClick = { entries = entries.toMutableList().also { it.removeAt(index) } }) { Text("删除此直播源") }
                                }
                            }
                        }
                    }
                    OutlinedButton(onClick = { entries = (entries + IptvSource("\u65b0\u76f4\u64ad\u6e90", "https://")).toMutableList() }, Modifier.fillMaxWidth()) { Text("\u6dfb\u52a0\u76f4\u64ad\u6e90") }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        val valid = entries.filter { it.name.isNotBlank() && (it.url.startsWith("https://") || it.url.startsWith("http://") || it.url.startsWith("file:")) }
                        if (valid.isEmpty()) message = "至少需要一个有效的 HTTP(S) 或本地文件直播源"
                        else { IptvStore.saveSources(this@IptvSettingsActivity, valid); message = "已保存 ${valid.size} 个直播源" }
                    }, Modifier.fillMaxWidth().height(52.dp)) { Text("保存直播源") }
                    Text(message, Modifier.padding(top = 8.dp))
                }
                if (showFileBrowser) DeviceFileBrowserDialog(
                    title = "选择 M3U 文件",
                    extensions = setOf("m3u", "m3u8"),
                    initialDirectory = android.os.Environment.getExternalStorageDirectory(),
                    onDismiss = { showFileBrowser = false; selectedSourceIndex = -1 },
                    onSelected = { picked ->
                        runCatching {
                            val folder = File(filesDir, "iptv-sources").apply { mkdirs() }
                            val target = File(folder, "playlist-${System.currentTimeMillis()}.${picked.extension.lowercase()}")
                            picked.inputStream().buffered().use { input -> target.outputStream().buffered().use({ output -> input.copyTo(output) }) }
                            entries = entries.toMutableList().also { rows ->
                                if (selectedSourceIndex in rows.indices) rows[selectedSourceIndex] = rows[selectedSourceIndex].copy(url = target.toURI().toString())
                            }
                            showFileBrowser = false
                            selectedSourceIndex = -1
                            message = "已导入 ${picked.name}"
                        }.onFailure { message = "导入失败：${it.localizedMessage ?: "无法读取文件"}" }
                    }
                )
            }
        }
    }
}