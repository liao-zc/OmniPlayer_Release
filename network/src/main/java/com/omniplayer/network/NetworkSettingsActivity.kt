package com.omniplayer.network

import com.omniplayer.core.ui.OmniActionButton

import com.omniplayer.core.ui.DeviceDirectoryBrowserDialog

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.window.Dialog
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

class NetworkSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF087F79))) {
                var sites by remember { mutableStateOf(NetworkSites.load(this@NetworkSettingsActivity).map { it.copy(enabled = true) }) }
                var editing by remember { mutableStateOf<NetworkSite?>(null) }
                var adding by remember { mutableStateOf(false) }
                var showDelete by remember { mutableStateOf(false) }
                var deleteIds by remember { mutableStateOf(setOf<String>()) }
                var message by remember { mutableStateOf("") }
                var folderPath by remember { mutableStateOf(NetworkSites.downloadPath(this@NetworkSettingsActivity)) }
                var savedFolderPath by remember { mutableStateOf(NetworkSites.downloadPath(this@NetworkSettingsActivity)) }
                var folderRoot by remember { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath) }
                var showFolderChooser by remember { mutableStateOf(false) }
                var showDirectoryPickerPrompt by remember { mutableStateOf(false) }
                BackHandler(enabled = showDirectoryPickerPrompt) { showDirectoryPickerPrompt = false }
                BackHandler(enabled = !showFolderChooser && !showDirectoryPickerPrompt) { finish() }
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "返回") }
                        Text("网播设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    Text("视频网站", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(sites, key = { it.id }) { site ->
                            ElevatedCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 1.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(site.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1)
                                        IconButton(onClick = { editing = site }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Edit, "编辑${site.name}") }
                                    }
                                    Text(site.homepage, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                }
                            }
                        }
                    }
                    OmniActionButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("添加视频网站") }
                    OmniActionButton(onClick = { deleteIds = emptySet(); showDelete = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Delete, null); Spacer(Modifier.width(8.dp)); Text("删除视频网站")
                    }
                    Text("下载位置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(folderPath, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    OmniActionButton(onClick = {
                        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                            android.widget.Toast.makeText(this@NetworkSettingsActivity, "请允许 OmniPlayer 管理文件后，再次选择下载文件夹。", android.widget.Toast.LENGTH_LONG).show()
                            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) }
                                .onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                        } else {
                            folderRoot = Environment.getExternalStorageDirectory().canonicalPath
                            val current = java.io.File(folderPath).let { if (it.isDirectory) it.canonicalPath else folderRoot }
                            folderPath = if (current == folderRoot || current.startsWith(folderRoot + java.io.File.separator)) current else folderRoot
                            showDirectoryPickerPrompt = true
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("选择下载文件夹") }
                    if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
                }
                if (showDirectoryPickerPrompt) AlertDialog(
                    onDismissRequest = { showDirectoryPickerPrompt = false },
                    title = { Text("选择存储文件夹") },
                    text = { Text("使用应用内文件夹选择器。可按“返回上级”浏览，也可随时取消，不会修改当前下载位置。") },
                    confirmButton = { TextButton(onClick = {
                        showDirectoryPickerPrompt = false
                        folderPath = savedFolderPath
                        showFolderChooser = true
                    }) { Text("开始浏览") } },
                    dismissButton = { TextButton(onClick = { showDirectoryPickerPrompt = false }) { Text("取消并返回") } }
                )
                if (showFolderChooser) DeviceDirectoryBrowserDialog(
                    title = "\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939",
                    initialDirectory = java.io.File(folderPath),
                    navigationRoot = java.io.File(folderRoot),
                    onDismiss = { folderPath = savedFolderPath; showFolderChooser = false },
                    onSelected = { selected ->
                        runCatching { com.omniplayer.core.SettingsStore.validateRoot(selected.absolutePath) }
                            .onSuccess {
                                NetworkSites.setDownloadPath(this@NetworkSettingsActivity, it.absolutePath)
                                folderPath = it.canonicalPath
                                savedFolderPath = it.canonicalPath
                                message = "\u5df2\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939"
                                showFolderChooser = false
                            }
                            .onFailure { message = "\u76ee\u5f55\u4e0d\u53ef\u7528\uff1a${it.localizedMessage}" }
                    }
                )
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
                                sites = (if (original == null) sites + updated else sites.map { if (it.id == original.id) updated else it }).map { it.copy(enabled = true) }
                                NetworkSites.save(this@NetworkSettingsActivity, sites)
                                if (original == null && sites.size == 1) NetworkSites.select(this@NetworkSettingsActivity, updated.id)
                                message = "已保存"
                                adding = false; editing = null
                            }.onFailure { message = it.message ?: "保存失败" }
                        }
                    )
                }
                if (showDelete) {
                    val deletableSites = sites
                    AlertDialog(
                        onDismissRequest = { showDelete = false },
                        title = { Text("删除视频网站") },
                        text = {
                            if (deletableSites.isEmpty()) Text("当前没有可删除的视频网站。")
                            else Column(Modifier.heightIn(max = 420.dp)) {
                                Text("选择要删除的网站，至少保留一个")
                                LazyColumn { items(deletableSites, key = { it.id }) { site ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = site.id in deleteIds, onCheckedChange = { checked ->
                                            val updated = if (checked) deleteIds + site.id else deleteIds - site.id
                                            if (updated.size < sites.size) deleteIds = updated else message = "至少保留一个视频网站。"
                                        })
                                        Text(site.name)
                                    }
                                } }
                            }
                        },
                        confirmButton = { TextButton(enabled = deleteIds.isNotEmpty() && deleteIds.size < sites.size, onClick = {
                            val selectedId = NetworkSites.selected(this@NetworkSettingsActivity)
                            sites = sites.filterNot { it.id in deleteIds }
                            NetworkSites.save(this@NetworkSettingsActivity, sites)
                            if (selectedId in deleteIds) sites.firstOrNull()?.let { NetworkSites.select(this@NetworkSettingsActivity, it.id) }
                            showDelete = false
                        }) { Text("删除所选") } },
                        dismissButton = { TextButton(onClick = { showDelete = false }) { Text("取消") } }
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
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true)
            OutlinedTextField(home, { home = it }, label = { Text("首页地址") }, singleLine = true)
            OutlinedTextField(search, { search = it }, label = { Text("搜索地址模板（使用 {query}）") }, minLines = 2)
        } },
        confirmButton = { TextButton(onClick = { onSave(name, home, search) }, enabled = name.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
