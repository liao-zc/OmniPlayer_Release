package com.omniplayer.network

import com.omniplayer.network.model.*

import com.omniplayer.core.ui.OmniActionButton

import com.omniplayer.core.ui.DeviceDirectoryBrowserDialog
import com.omniplayer.core.ui.DeviceFileBrowserDialog
import com.omniplayer.core.ui.OmniManagedEntryCard

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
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
                var parseSources by remember { mutableStateOf(NetworkParseSources.load(this@NetworkSettingsActivity)) }
                var editingParse by remember { mutableStateOf<NetworkParseSource?>(null) }
                var addingParse by remember { mutableStateOf(false) }
                var showDefaultParse by remember { mutableStateOf(false) }
                var showImportParse by remember { mutableStateOf(false) }
                var importText by remember { mutableStateOf("") }
                var selectedParse by remember { mutableStateOf(NetworkParseSources.selected(this@NetworkSettingsActivity)) }
                var scriptConfig by remember { mutableStateOf(NetworkScriptConfig.load(this@NetworkSettingsActivity)) }
                var scriptUrl by remember { mutableStateOf(scriptConfig.remoteUrl) }
                var desktopUserAgent by remember { mutableStateOf(scriptConfig.desktopUserAgent) }
                var showScriptFileChooser by remember { mutableStateOf(false) }
                var showScriptParseSettings by remember { mutableStateOf(false) }
                BackHandler(enabled = showDirectoryPickerPrompt) { showDirectoryPickerPrompt = false }
                BackHandler(enabled = showScriptParseSettings && !showFolderChooser && !showDirectoryPickerPrompt && !showScriptFileChooser) { showScriptParseSettings = false }
                BackHandler(enabled = !showScriptParseSettings && !showFolderChooser && !showDirectoryPickerPrompt && !showScriptFileChooser) { finish() }
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (showScriptParseSettings) showScriptParseSettings = false else finish() }) { Icon(Icons.Default.ArrowBack, "返回") }
                        Text(if (showScriptParseSettings) "脚本与解析设置" else "网播设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    if (!showScriptParseSettings) Text("视频网站", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (!showScriptParseSettings) {
                        items(sites, key = { it.id }) { site ->
                            OmniManagedEntryCard(title = site.name, subtitle = site.homepage, onEdit = { editing = site })
                        }
                        }
                        if (showScriptParseSettings) {
                        item(key = "network-script-config") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                                Text("脚本配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (scriptConfig.useLocalFile) "当前使用手机中的脚本文件" else "当前使用网络脚本",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(scriptConfig.displayValue, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                Text(
                                    "\u5185\u7f6e\u89e3\u6790\u5931\u8d25\u65f6\u4f1a\u52a0\u8f7d\u8be5\u811a\u672c\u5e76\u5728\u7f51\u9875\u64ad\u653e\u5668\u5185\u6267\u884c\uff1b\u811a\u672c\u4e3a\u7a7a\u6216\u52a0\u8f7d\u5931\u8d25\u65f6\u4ecd\u4f7f\u7528\u5185\u7f6e\u89e3\u6790\u3002",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("\u684c\u9762\u7248 UA", style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "\u90e8\u5206\u811a\u672c\u57fa\u4e8e\u684c\u9762\u9875\u9762\u7ed3\u6784\u7f16\u5199\uff0c\u5f00\u542f\u540e\u7f51\u9875\u64ad\u653e\u5668\u4f1a\u4f7f\u7528\u684c\u9762\u6d4f\u89c8\u5668\u6807\u8bc6\u3002",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = desktopUserAgent,
                                        onCheckedChange = {
                                            desktopUserAgent = it
                                            NetworkScriptConfig.saveDesktopUserAgent(this@NetworkSettingsActivity, it)
                                            scriptConfig = NetworkScriptConfig.load(this@NetworkSettingsActivity)
                                            message = if (it) "\u5df2\u5f00\u542f\u684c\u9762\u7248 UA" else "\u5df2\u5173\u95ed\u684c\u9762\u7248 UA"
                                        }
                                    )
                                }
                                OutlinedTextField(
                                    value = scriptUrl,
                                    onValueChange = { scriptUrl = it },
                                    label = { Text("脚本地址") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OmniActionButton(
                                    onClick = {
                                        runCatching { NetworkScriptConfig.saveRemote(this@NetworkSettingsActivity, scriptUrl) }
                                            .onSuccess {
                                                NetworkScriptLoader.invalidate()
                                                NetworkScriptLoader.preload(applicationContext)
                                                scriptConfig = NetworkScriptConfig.load(this@NetworkSettingsActivity)
                                                message = "已保存并使用网络脚本"
                                            }
                                            .onFailure { message = it.localizedMessage ?: "脚本地址无效" }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("保存并使用网络脚本") }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    OmniActionButton(
                                        onClick = { showScriptFileChooser = true },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("从手机选择脚本文件") }
                                    OmniActionButton(
                                        onClick = {
                                            NetworkScriptConfig.useDefault(this@NetworkSettingsActivity)
                                            NetworkScriptLoader.invalidate()
                                            NetworkScriptLoader.preload(applicationContext)
                                            scriptConfig = NetworkScriptConfig.load(this@NetworkSettingsActivity)
                                            scriptUrl = scriptConfig.remoteUrl
                                            message = "已恢复默认脚本地址"
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("恢复默认") }
                                }
                            }
                        }
                        item(key = "parse-header") {
                            Text("解析源", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
                        }
                        items(parseSources, key = { "parse-${it.id}" }) { source ->
                            val mark = if (source.id == selectedParse) "\uff08\u9ed8\u8ba4\uff09" else ""
                            val kindName = when (source.kind) {
                                ParseKind.CLOUD -> "\u4e91\u7aef\u76f4\u8fde"
                                ParseKind.WEB_PAGE -> "\u89e3\u6790\u9875"
                                ParseKind.JSON_API -> "\u8d44\u6e90\u5e93"
                            }
                            OmniManagedEntryCard(
                                title = source.name + mark,
                                subtitle = (if (source.enabled) "" else "\u5df2\u505c\u7528 \u00b7 ") + kindName + " \u00b7 " + source.endpoint,
                                onEdit = {
                                    if (source.kind == ParseKind.CLOUD) message = "\u65e0\u635f\u4e91\u89e3\u6790\u4e3a\u5185\u7f6e\u4e91\u7aef\u76f4\u8fde\uff0c\u65e0\u9700\u914d\u7f6e\u5730\u5740"
                                    else editingParse = source
                                }
                            )
                        }
                        item(key = "parse-actions") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (parseSources.isEmpty()) {
                                    Text(
                                        "\u5c1a\u672a\u914d\u7f6e\u89e3\u6790\u6e90\uff1a\u5f53\u524d\u4ec5\u4f7f\u7528\u7ad9\u70b9\u516c\u5f00\u76f4\u94fe\u3002\u53ef\u70b9\u51fb\u201c\u6279\u91cf\u5bfc\u5165\u89e3\u6790\u6e90\u201d\u7c98\u8d34\u811a\u672c\u4e2d\u7684\u63a5\u53e3\u5217\u8868\u3002",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                OmniActionButton(onClick = { addingParse = true }, modifier = Modifier.fillMaxWidth()) { Text("\u6dfb\u52a0\u89e3\u6790\u6e90") }
                                OmniActionButton(onClick = { importText = ""; showImportParse = true }, modifier = Modifier.fillMaxWidth()) { Text("\u6279\u91cf\u5bfc\u5165\u89e3\u6790\u6e90") }
                                OmniActionButton(onClick = { showDefaultParse = true }, modifier = Modifier.fillMaxWidth()) { Text("\u9009\u62e9\u9ed8\u8ba4\u89e3\u6790\u6e90") }
                            }
                        }
                        }
                    }
                    if (!showScriptParseSettings) OmniActionButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("添加视频网站") }
                    if (!showScriptParseSettings) OmniActionButton(onClick = { deleteIds = emptySet(); showDelete = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Delete, null); Spacer(Modifier.width(8.dp)); Text("删除视频网站")
                    }
                    if (!showScriptParseSettings) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Text("\u811a\u672c\u914d\u7f6e", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            OmniActionButton(onClick = { showScriptParseSettings = true }, modifier = Modifier.fillMaxWidth()) { Text("\u6253\u5f00\u811a\u672c\u914d\u7f6e") }
                        }
                    }
                    if (!showScriptParseSettings) Text("下载位置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (!showScriptParseSettings) Text(folderPath, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    if (!showScriptParseSettings) OmniActionButton(onClick = {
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
                if (showScriptFileChooser) DeviceFileBrowserDialog(
                    title = "选择网络播放脚本",
                    extensions = setOf("js"),
                    initialDirectory = java.io.File(folderRoot),
                    navigationRoot = java.io.File(folderRoot),
                    onDismiss = { showScriptFileChooser = false },
                    onSelected = { file ->
                        runCatching {
                            require(file.length() in 1..(2L * 1024 * 1024)) { "脚本文件为空或超过 2 MB" }
                            NetworkScriptConfig.saveLocal(this@NetworkSettingsActivity, file)
                        }.onSuccess {
                            NetworkScriptLoader.invalidate()
                            NetworkScriptLoader.preload(applicationContext)
                            scriptConfig = NetworkScriptConfig.load(this@NetworkSettingsActivity)
                            showScriptFileChooser = false
                            message = "已导入并使用本地脚本文件"
                        }.onFailure { message = it.localizedMessage ?: "脚本导入失败" }
                    }
                )
                if (addingParse || editingParse != null) {
                    val originalParse = editingParse
                    ParseSourceEditorDialog(
                        initial = originalParse,
                        onDismiss = { addingParse = false; editingParse = null },
                        onSave = { name, kind, endpoint, enabled ->
                            runCatching {
                                require(name.isNotBlank()) { "名称不能为空" }
                                require(endpoint.startsWith("https://") || endpoint.startsWith("http://")) { "地址必须是 http 或 https" }
                                require(if (kind == ParseKind.WEB_PAGE) endpoint.contains("{url}") else endpoint.contains("{title}")) {
                                    if (kind == ParseKind.WEB_PAGE) "解析页地址需要包含 {url}" else "资源库地址需要包含 {title}"
                                }
                                val updated = NetworkParseSource(originalParse?.id ?: NetworkParseSources.nextId(), name.trim(), kind, endpoint.trim(), enabled)
                                parseSources = if (originalParse == null) parseSources + updated
                                else parseSources.map { if (it.id == originalParse.id) updated else it }
                                NetworkParseSources.save(this@NetworkSettingsActivity, parseSources)
                                if (selectedParse.isBlank()) {
                                    NetworkParseSources.select(this@NetworkSettingsActivity, updated.id)
                                    selectedParse = updated.id
                                }
                                message = "已保存"
                                addingParse = false; editingParse = null
                            }.onFailure { message = it.message ?: "保存失败" }
                        }
                    )
                }
                if (showImportParse) {
                    AlertDialog(
                        onDismissRequest = { showImportParse = false },
                        title = { Text("批量导入解析源") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("每行一个：名称|类型|地址（类型可填 web 或 api，也可省略自动识别）。也支持粘贴 JSON 数组。", style = MaterialTheme.typography.bodySmall)
                                OutlinedTextField(
                                    importText,
                                    { importText = it },
                                    label = { Text("解析源列表") },
                                    placeholder = { Text("虾米解析|web|https://example.com/jx/?url=\n资源库|api|https://example.com/api?title={title}&episode={episode}") },
                                    minLines = 6
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                val added = NetworkParseSources.importFromText(this@NetworkSettingsActivity, importText)
                                parseSources = NetworkParseSources.load(this@NetworkSettingsActivity)
                                selectedParse = NetworkParseSources.selected(this@NetworkSettingsActivity)
                                message = if (added > 0) "已导入 $added 个解析源（重复地址自动跳过）" else "没有识别到可用的解析源，请检查格式或地址占位符"
                                if (added > 0) showImportParse = false
                            }, enabled = importText.isNotBlank()) { Text("导入") }
                        },
                        dismissButton = { TextButton(onClick = { showImportParse = false }) { Text("取消") } }
                    )
                }
                if (showDefaultParse) {
                    AlertDialog(
                        onDismissRequest = { showDefaultParse = false },
                        title = { Text("选择默认解析源") },
                        text = {
                            Column {
                                if (parseSources.isEmpty()) Text("还没有解析源，请先添加。")
                                parseSources.forEach { source ->
                                    Row(Modifier.fillMaxWidth().clickable {
                                        NetworkParseSources.select(this@NetworkSettingsActivity, source.id)
                                        selectedParse = source.id
                                        showDefaultParse = false
                                    }, verticalAlignment = Alignment.CenterVertically) {
                                        RadioButton(selected = source.id == selectedParse, onClick = null)
                                        Text(source.name + if (source.enabled) "" else "（已停用）", Modifier.padding(start = 6.dp), maxLines = 1)
                                    }
                                }
                            }
                        },
                        confirmButton = { TextButton(onClick = { showDefaultParse = false }) { Text("关闭") } }
                    )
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
private fun ParseSourceEditorDialog(initial: NetworkParseSource?, onDismiss: () -> Unit, onSave: (String, ParseKind, String, Boolean) -> Unit) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var kind by remember(initial) { mutableStateOf(initial?.kind ?: ParseKind.WEB_PAGE) }
    var endpoint by remember(initial) { mutableStateOf(initial?.endpoint.orEmpty()) }
    var enabled by remember(initial) { mutableStateOf(initial?.enabled ?: true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加解析源" else "编辑解析源") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("类型", style = MaterialTheme.typography.bodyMedium)
                    RadioButton(selected = kind == ParseKind.WEB_PAGE, onClick = { kind = ParseKind.WEB_PAGE })
                    Text("解析页")
                    RadioButton(selected = kind == ParseKind.JSON_API, onClick = { kind = ParseKind.JSON_API })
                    Text("资源库")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = enabled, onCheckedChange = { enabled = it })
                    Text("启用该解析源")
                }
                OutlinedTextField(
                    endpoint,
                    { endpoint = it },
                    label = { Text(if (kind == ParseKind.WEB_PAGE) "解析页地址（使用 {url}）" else "资源库地址（使用 {title}、{episode}）") },
                    minLines = 2
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, kind, endpoint, enabled) }, enabled = name.isNotBlank() && endpoint.isNotBlank()) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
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
