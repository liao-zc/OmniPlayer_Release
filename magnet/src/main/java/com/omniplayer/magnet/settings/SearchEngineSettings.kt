package com.omniplayer.magnet
import com.omniplayer.core.*
import com.omniplayer.core.ui.OmniActionButton
import com.omniplayer.core.ui.OmniManagementCard
import com.omniplayer.core.ui.OmniManagedEntryCard
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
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
import org.json.JSONArray
import org.json.JSONObject

object SearchEngineStore {
    private const val KEY = "search-engines-v1"
    private const val DEFAULT_NAME = "BD电影首发站"

    fun defaultName() = DEFAULT_NAME

    @Synchronized
    fun load(context: Context): List<SearchProvider> {
        val prefs = SettingsStore.prefs(context)
        val raw = prefs.getString(KEY, null)
        if (raw != null) {
            val loaded = runCatching {
                val rows = JSONArray(raw)
                (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
                    SearchProvider(row.optString("name"), row.optString("homepage"), row.optString("queryUrl").takeIf(String::isNotBlank))
                } }
            }.getOrDefault(emptyList()).filter(::valid).filterNot { isRemovedEngine(it.homepage) }.take(10)
            if (loaded.isNotEmpty()) {
                val missingClg = builtInProviders.filter { it.name == "clg63.top" && loaded.none { row -> row.homepage.contains("clg63.top", true) } }
                val upgraded = (loaded + missingClg).take(10)
                val hadRemovedEngine = runCatching {
                    val rows = JSONArray(raw)
                    (0 until rows.length()).any { isRemovedEngine(rows.optJSONObject(it)?.optString("homepage").orEmpty()) }
                }.getOrDefault(false)
                val savedDefault = prefs.getString("search-name", DEFAULT_NAME) ?: DEFAULT_NAME
                val migratedDefault = upgraded.firstOrNull { it.name == savedDefault }?.name ?: DEFAULT_NAME
                if (upgraded.size != loaded.size || hadRemovedEngine || migratedDefault != savedDefault)
                    save(context, upgraded, migratedDefault)
                return upgraded
            }
        }
        val legacyName = prefs.getString("custom-name", "")?.trim().orEmpty()
        val legacyUrl = prefs.getString("custom-url", "")?.trim().orEmpty()
        val migrated = (builtInProviders + if (legacyName.isNotBlank() && !isRemovedEngine(legacyUrl) && (legacyUrl.startsWith("https://") || legacyUrl.startsWith("http://")))
            listOf(SearchProvider(legacyName, legacyUrl, legacyUrl.takeIf { it.contains("%s") })) else emptyList()).distinctBy { it.name }.take(10)
        save(context, migrated, DEFAULT_NAME)
        return migrated
    }

    @Synchronized
    fun save(context: Context, engines: List<SearchProvider>, defaultName: String) {
        require(engines.size in 1..10) { "搜索引擎数量需为 1–10 个" }
        require(engines.all(::valid)) { "每个引擎都需要名称和有效的 HTTP(S) 地址" }
        require(engines.map { it.name.trim().lowercase() }.distinct().size == engines.size) { "引擎名称不能重复" }
        val rows = JSONArray()
        engines.forEach { rows.put(JSONObject().put("name", it.name.trim()).put("homepage", it.homepage.trim()).put("queryUrl", it.queryUrl?.trim().orEmpty())) }
        val selected = engines.firstOrNull { it.name == defaultName } ?: engines.first()
        SettingsStore.prefs(context).edit().putString(KEY, rows.toString())
            .putString("search-name", selected.name).putString("search-url", selected.homepage).apply()
    }

    fun saveValidation(engine: SearchProvider) {
        require(valid(engine)) { "请输入名称和有效的 HTTP(S) 网站地址" }
    }

    private fun isRemovedEngine(url: String): Boolean = runCatching {
        val host = android.net.Uri.parse(url).host.orEmpty().lowercase()
        host == "clg.im" || host.endsWith(".clg.im") || host == "mjf2020.com" || host.endsWith(".mjf2020.com")
    }.getOrDefault(false)

    private fun valid(engine: SearchProvider) = engine.name.isNotBlank() &&
        (engine.homepage.startsWith("https://", true) || engine.homepage.startsWith("http://", true)) &&
        (engine.queryUrl.isNullOrBlank() || engine.queryUrl.startsWith("https://", true) || engine.queryUrl.startsWith("http://", true))
}

class SearchEngineSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = SettingsStore.prefs(this)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF087F79))) {
                val engines = remember { mutableStateListOf<SearchProvider>().apply { addAll(SearchEngineStore.load(this@SearchEngineSettingsActivity)) } }
                var defaultName by remember { mutableStateOf(prefs.getString("search-name", SearchEngineStore.defaultName()) ?: SearchEngineStore.defaultName()) }
                var message by remember { mutableStateOf("") }
                var editingIndex by remember { mutableIntStateOf(-1) }
                var addingEngine by remember { mutableStateOf(false) }
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "返回磁播设置")
                        }
                        Text("搜索引擎管理", style = MaterialTheme.typography.titleLarge)
                    }
                    Text("可编辑或删除当前引擎，最多 10 个。搜索地址模板可用 %s 表示关键词；留空时会尝试填写网页搜索框。", style = MaterialTheme.typography.bodySmall)
                    OmniActionButton(onClick = {
                        if (engines.size >= 10) message = "最多只能配置 10 个搜索引擎"
                        else {
                            val number = engines.size + 1
                            engines.add(SearchProvider("自定义引擎 $number", "https://example.com/", "https://example.com/?q=%s"))
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("添加搜索引擎（${engines.size}/10）") }
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        engines.forEachIndexed { index, row ->
                            OmniManagedEntryCard(
                                title = if (defaultName == row.name) "?? ? ${row.name}" else row.name,
                                subtitle = row.homepage,
                                selected = defaultName == row.name,
                                selectable = true,
                                onSelect = { defaultName = row.name },
                                onEdit = { editingIndex = index },
                                onDelete = {
                                    if (engines.size <= 1) message = "??????????"
                                    else { engines.removeAt(index); if (defaultName == row.name) defaultName = engines.first().name }
                                }
                            )
                        }
                    }
                    OmniActionButton(onClick = {
                        runCatching { SearchEngineStore.save(this@SearchEngineSettingsActivity, engines.toList(), defaultName); message = "已保存 ${engines.size} 个搜索引擎，默认：$defaultName" }
                            .onFailure { message = "保存失败：${it.localizedMessage}" }
                    }, modifier = Modifier.fillMaxWidth()) { Text("保存搜索引擎") }
                    if (addingEngine || editingIndex in engines.indices) {
                        val original = if (addingEngine) null else engines[editingIndex]
                        EngineEditorDialog(
                            initial = original,
                            onDismiss = { addingEngine = false; editingIndex = -1 },
                            onSave = { updated ->
                                val previousName = original?.name
                                val duplicate = engines.withIndex().any { (index, row) -> row.name.equals(updated.name, ignoreCase = true) && (original == null || index != editingIndex) }
                                if (duplicate) message = "搜索引擎名称不能重复"
                                else {
                                    if (original == null) engines.add(updated)
                                    else engines[editingIndex] = updated
                                    if (previousName == defaultName) defaultName = updated.name
                                    addingEngine = false; editingIndex = -1; message = ""
                                }
                            },
                            onError = { message = it }
                        )
                    }
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}


@Composable
private fun EngineEditorDialog(initial: SearchProvider?, onDismiss: () -> Unit, onSave: (SearchProvider) -> Unit, onError: (String) -> Unit) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var homepage by remember(initial) { mutableStateOf(initial?.homepage.orEmpty()) }
    var query by remember(initial) { mutableStateOf(initial?.queryUrl.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "??????" else "??????") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("????") }, singleLine = true)
            OutlinedTextField(homepage, { homepage = it }, label = { Text("??????") }, singleLine = true)
            OutlinedTextField(query, { query = it }, label = { Text("???????%s ??????????") }, minLines = 2)
        } },
        confirmButton = { TextButton(onClick = {
            val engine = SearchProvider(name.trim(), homepage.trim(), query.trim().ifBlank { null })
            runCatching { require(engine.name.isNotBlank()) { "???????" }; SearchEngineStore.saveValidation(engine) }
                .onSuccess { onSave(engine) }.onFailure { onError(it.message ?: "????????") }
        }, enabled = name.isNotBlank()) { Text("??") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("??") } }
    )
}
