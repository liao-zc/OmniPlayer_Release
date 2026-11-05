package com.omniplayer.network

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile

class NetworkSettingsActivity : ComponentActivity() {
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            NetworkSites.setDownloadTree(this, uri.toString())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF087F79))) {
                var sites by remember { mutableStateOf(NetworkSites.load(this@NetworkSettingsActivity)) }
                var editing by remember { mutableStateOf<NetworkSite?>(null) }
                var adding by remember { mutableStateOf(false) }
                var message by remember { mutableStateOf("") }
                BackHandler { finish() }
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "返回") }
                        Text("网络播放设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    Text("视频网站", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(sites, key = { it.id }) { site ->
                            ElevatedCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(site.name, style = MaterialTheme.typography.titleMedium)
                                            Text(site.homepage, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                        }
                                        Switch(checked = site.enabled, onCheckedChange = { enabled ->
                                            if (!enabled && sites.count { it.enabled } <= 1) {
                                                message = "至少保留一个启用的网站"
                                            } else {
                                                sites = sites.map { if (it.id == site.id) it.copy(enabled = enabled) else it }
                                                NetworkSites.save(this@NetworkSettingsActivity, sites)
                                                message = ""
                                            }
                                        })
                                        IconButton(onClick = { editing = site }) { Icon(Icons.Default.Edit, "编辑站点") }
                                        if (site.id !in NetworkSites.defaults.map { it.id }) IconButton(onClick = {
                                            sites = sites.filterNot { it.id == site.id }
                                            NetworkSites.save(this@NetworkSettingsActivity, sites)
                                            if (NetworkSites.selected(this@NetworkSettingsActivity) == site.id) {
                                                sites.firstOrNull { it.enabled }?.let { NetworkSites.select(this@NetworkSettingsActivity, it.id) }
                                            }
                                        }) { Icon(Icons.Default.Delete, "删除站点") }
                                    }
                                    Text("搜索地址模板：${site.searchTemplate}", style = MaterialTheme.typography.labelSmall, maxLines = 2)
                                }
                            }
                        }
                    }
                    OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("添加视频网站") }
                    Text("下载位置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val selectedFolder = NetworkSites.downloadTree(this@NetworkSettingsActivity)
                    Text(
                        selectedFolder?.let { runCatching { DocumentFile.fromTreeUri(this@NetworkSettingsActivity, android.net.Uri.parse(it))?.name }.getOrNull() }
                            ?: "OmniPlayer 应用专属下载目录",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedButton(onClick = { folderPicker.launch(selectedFolder?.let(android.net.Uri::parse)) }, modifier = Modifier.fillMaxWidth()) { Text("选择下载文件夹") }
                    Text("脚本只能用于你有权访问的内容；本版本不提供绕过会员、DRM 或网站访问限制的解析。", style = MaterialTheme.typography.bodySmall)
                    if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
                }
                if (adding || editing != null) {
                    val original = editing
                    SiteEditorDialog(
                        initial = original,
                        onDismiss = { adding = false; editing = null },
                        onSave = { name, home, search ->
                            runCatching {
                                require(home.startsWith("https://") || home.startsWith("http://")) { "首页必须是 http 或 https 地址" }
                                require(search.contains("{query}")) { "搜索地址模板需要包含 {query}" }
                                require(search.startsWith("https://") || search.startsWith("http://")) { "搜索地址模板必须是 http 或 https 地址" }
                                val id = original?.id ?: "custom-${System.currentTimeMillis()}"
                                val updated = NetworkSite(id, name.trim(), home.trim(), search.trim(), true)
                                sites = if (original == null) sites + updated else sites.map { if (it.id == original.id) updated else it }
                                NetworkSites.save(this@NetworkSettingsActivity, sites)
                                if (original == null && sites.size == 1) NetworkSites.select(this@NetworkSettingsActivity, updated.id)
                                message = "已保存"
                                adding = false
                                editing = null
                            }.onFailure { message = it.message ?: "保存失败" }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SiteEditorDialog(initial: NetworkSite?, onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var home by remember(initial) { mutableStateOf(initial?.homepage.orEmpty()) }
    var search by remember(initial) { mutableStateOf(initial?.searchTemplate.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加视频网站" else "编辑视频网站") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true)
                OutlinedTextField(home, { home = it }, label = { Text("首页地址") }, singleLine = true)
                OutlinedTextField(search, { search = it }, label = { Text("搜索地址模板（使用 {query}）") }, minLines = 2)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, home, search) }, enabled = name.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
