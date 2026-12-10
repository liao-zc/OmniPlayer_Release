package com.omniplayer.network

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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

class MovieSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79))) {
                var sources by remember { mutableStateOf(MovieSources.load(this@MovieSettingsActivity)) }
                var editing by remember { mutableStateOf<MovieSource?>(null) }
                var adding by remember { mutableStateOf(false) }
                var message by remember { mutableStateOf("") }
                Column(Modifier.fillMaxSize().background(Color(0xFFF3F7F8)).safeDrawingPadding().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "返回") }
                        Column(Modifier.weight(1f)) {
                            Text("影播设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text("接口源 · 推荐内容 · 播放管理", style = MaterialTheme.typography.bodySmall, color = Color(0xFF78909C))
                        }
                    }
                    Text("单仓和多仓配置会自动读取兼容的标准 CMS API。依赖脚本的源不会运行脚本。", style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(sources, key = { it.id }) { source ->
                            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(source.enabled, { checked ->
                                        sources = sources.map { if (it.id == source.id) it.copy(enabled = checked) else it }
                                        MovieSources.save(this@MovieSettingsActivity, sources)
                                    })
                                    Column(Modifier.weight(1f)) {
                                        Text(source.name, fontWeight = FontWeight.SemiBold)
                                        Text(source.url, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                    }
                                    IconButton(onClick = { editing = source }) { Icon(Icons.Default.Edit, "编辑 ${source.name}") }
                                    IconButton(onClick = {
                                        sources = sources.filterNot { it.id == source.id }
                                        MovieSources.save(this@MovieSettingsActivity, sources)
                                    }) { Icon(Icons.Default.Delete, "删除 ${source.name}") }
                                }
                            }
                        }
                    }
                    Button(onClick = { adding = true }, Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Text("添加接口源") }
                    if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
                }
                if (adding || editing != null) {
                    val original = editing
                    SourceDialog(original, { adding = false; editing = null }) { name, url ->
                        runCatching {
                            require(name.isNotBlank()) { "接口源名称不能为空" }
                            require(url.startsWith("http://") || url.startsWith("https://")) { "地址必须使用 HTTP 或 HTTPS" }
                            val id = original?.id ?: "custom-${System.currentTimeMillis()}"
                            val updated = MovieSource(id, name.trim(), url.trim())
                            sources = if (original == null) sources + updated else sources.map { if (it.id == id) updated else it }
                            MovieSources.save(this@MovieSettingsActivity, sources)
                            adding = false; editing = null; message = ""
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
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (initial == null) "添加接口源" else "编辑接口源") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true)
            OutlinedTextField(url, { url = it }, label = { Text("配置或 CMS API 地址") }, minLines = 2)
        } },
        confirmButton = { TextButton(onClick = { onSave(name, url) }, enabled = name.isNotBlank() && url.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
