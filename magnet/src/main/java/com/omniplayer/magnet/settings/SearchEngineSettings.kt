package com.omniplayer.magnet

import com.omniplayer.core.ui.useDarkSystemBarIconsOnEdgeToEdge

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.omniplayer.core.*
import com.omniplayer.core.ui.OmniActionButton
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

object SearchEngineStore {
    private const val KEY = "search-engines-v1"
    private const val NAME_MIGRATION_KEY = "search-engine-names-canonicalized-v1"
    private const val CATALOG_REVISION_KEY = "search-engine-catalog-revision"
    private const val MAX_ENGINES = 20

    fun defaultName(context: Context): String {
        val bundledDefault = SearchProviderCatalog.load(context).defaultProvider.name
        val active = selectable(context)
        return active.firstOrNull { it.name == bundledDefault }?.name ?: active.firstOrNull()?.name.orEmpty()
    }

    fun selectable(context: Context, providers: List<SearchProvider> = load(context)): List<SearchProvider> =
        providers.filter { it.enabled && it.available != false }

    fun profile(context: Context, provider: SearchProvider): SearchProviderProfile? =
        SearchProviderCatalog.load(context).profileFor(provider)

    @Synchronized
    fun load(context: Context): List<SearchProvider> {
        val catalog = SearchProviderCatalog.load(context)
        val prefs = SettingsStore.prefs(context)
        val raw = prefs.getString(KEY, null)
        if (raw != null) {
            val loaded = runCatching {
                val rows = JSONArray(raw)
                (0 until rows.length()).mapNotNull { index ->
                    rows.optJSONObject(index)?.let { row ->
                        SearchProvider(
                            row.optString("name"),
                            row.optString("homepage"),
                            row.optString("queryUrl").takeIf(String::isNotBlank),
                            row.optBoolean("enabled", true),
                            if (row.has("available") && !row.isNull("available")) row.optBoolean("available") else null,
                            row.optString("checkMessage")
                        )
                    }
                }
            }.getOrDefault(emptyList()).filter(::valid)
                .mapNotNull { migrateLegacySearchProvider(it, catalog) }
                .distinctBy { canonicalHomepage(it.homepage) }
                .take(MAX_ENGINES)
            if (loaded.isNotEmpty()) {
                val repairBundledNames = !prefs.getBoolean(NAME_MIGRATION_KEY, false)
                val normalized = if (repairBundledNames) loaded.map { provider ->
                    catalog.definitionForHomepage(provider.homepage)?.profile?.provider?.copy(
                        enabled = provider.enabled, available = provider.available, checkMessage = provider.checkMessage
                    ) ?: provider
                } else loaded
                val required = catalog.definitions.filter { it.alwaysInclude }
                    .map { it.profile.provider }
                    .filterNot { builtin -> normalized.any { canonicalHomepage(it.homepage) == canonicalHomepage(builtin.homepage) } }
                val savedCatalogRevision = prefs.getInt(CATALOG_REVISION_KEY, 1)
                val newlyBundled = catalog.definitions
                    .filter { it.introducedRevision > savedCatalogRevision && it.introducedRevision <= catalog.revision }
                    .map { it.profile.provider }
                val upgraded = (normalized + required + newlyBundled)
                    .distinctBy { canonicalHomepage(it.homepage) }
                    .take(MAX_ENGINES)
                val hadRetiredSource = runCatching {
                    val rows = JSONArray(raw)
                    (0 until rows.length()).any { catalog.isRetired(rows.optJSONObject(it)?.optString("homepage").orEmpty()) }
                }.getOrDefault(false)
                val savedDefault = prefs.getString("search-name", catalog.defaultProvider.name) ?: catalog.defaultProvider.name
                val migratedName = catalog.definitions.firstOrNull { savedDefault in it.legacyNames }?.profile?.provider?.name
                val selected = upgraded.firstOrNull { it.name == savedDefault }?.name
                    ?: migratedName?.takeIf { name -> upgraded.any { it.name == name } }
                    ?: upgraded.firstOrNull { canonicalHomepage(it.homepage) == canonicalHomepage(catalog.defaultProvider.homepage) }?.name
                    ?: upgraded.first().name
                if (upgraded != loaded || hadRetiredSource || selected != savedDefault || repairBundledNames || savedCatalogRevision != catalog.revision) {
                    save(context, upgraded, selected)
                }
                prefs.edit().putInt(CATALOG_REVISION_KEY, catalog.revision).apply()
                return upgraded
            }
        }

        val legacyName = prefs.getString("custom-name", "")?.trim().orEmpty()
        val legacyUrl = prefs.getString("custom-url", "")?.trim().orEmpty()
        val custom = SearchProvider(legacyName, legacyUrl, legacyUrl.takeIf { it.contains("%s") })
            .takeIf { legacyName.isNotBlank() && valid(it) && !catalog.isRetired(legacyUrl) }
        val initial = (catalog.providers + listOfNotNull(custom))
            .distinctBy { canonicalHomepage(it.homepage) }
            .take(MAX_ENGINES)
        save(context, initial, catalog.defaultProvider.name)
        prefs.edit().putInt(CATALOG_REVISION_KEY, catalog.revision).apply()
        return initial
    }

    @Synchronized
    fun save(context: Context, engines: List<SearchProvider>, defaultName: String) {
        require(engines.size in 1..MAX_ENGINES) { "\u641c\u7d22\u5f15\u64ce\u6570\u91cf\u9700\u4e3a 1 \u5230 $MAX_ENGINES \u4e2a" }
        require(engines.all(::valid)) { "\u6bcf\u4e2a\u641c\u7d22\u5f15\u64ce\u90fd\u9700\u8981\u540d\u79f0\u548c\u6709\u6548\u7684 HTTP(S) \u5730\u5740" }
        require(engines.map { it.name.trim().lowercase() }.distinct().size == engines.size) { "\u641c\u7d22\u5f15\u64ce\u540d\u79f0\u4e0d\u80fd\u91cd\u590d" }
        val rows = JSONArray()
        engines.forEach { rows.put(JSONObject().put("name", it.name.trim()).put("homepage", it.homepage.trim()).put("queryUrl", it.queryUrl?.trim().orEmpty()).put("enabled", it.enabled).put("available", it.available ?: JSONObject.NULL).put("checkMessage", it.checkMessage)) }
        val selected = engines.firstOrNull { it.name == defaultName && it.enabled && it.available != false }
            ?: engines.firstOrNull { it.enabled && it.available != false } ?: engines.first()
        SettingsStore.prefs(context).edit().putString(KEY, rows.toString())
            .putString("search-name", selected.name).putString("search-url", selected.homepage)
            .putBoolean(NAME_MIGRATION_KEY, true)
            .putInt(CATALOG_REVISION_KEY, SearchProviderCatalog.load(context).revision)
            .apply()
    }

    fun saveValidation(engine: SearchProvider) {
        require(valid(engine)) { "\u9700\u8981\u6709\u540d\u79f0\u548c\u6709\u6548\u7684 HTTP(S) \u5730\u5740" }
    }

    fun select(context: Context, engine: SearchProvider) {
        require(load(context).any { canonicalHomepage(it.homepage) == canonicalHomepage(engine.homepage) && it.enabled && it.available != false }) {
            "\u641c\u7d22\u5f15\u64ce\u5df2\u4e0d\u5b58\u5728"
        }
        SettingsStore.prefs(context).edit()
            .putString("search-name", engine.name)
            .putString("search-url", engine.homepage)
            .apply()
    }

    private fun canonicalHomepage(url: String): String = runCatching {
        "${Uri.parse(url).scheme?.lowercase()}://${Uri.parse(url).host?.lowercase()}/"
    }.getOrDefault(url.trim().trimEnd('/').lowercase())

    private fun migrateLegacySearchProvider(engine: SearchProvider, catalog: SearchProviderCatalog): SearchProvider? {
        if (catalog.isRetired(engine.homepage)) return null
        val definition = catalog.definitionForHomepage(engine.homepage) ?: return engine
        return if (definition.legacyHomepages.any { canonicalHomepage(it) == canonicalHomepage(engine.homepage) }) {
            definition.profile.provider.copy(enabled = engine.enabled, available = engine.available, checkMessage = engine.checkMessage)
        } else engine
    }

    private fun valid(engine: SearchProvider): Boolean = engine.name.isNotBlank() &&
        (engine.homepage.startsWith("https://", true) || engine.homepage.startsWith("http://", true)) &&
        (engine.queryUrl.isNullOrBlank() || engine.queryUrl.startsWith("https://", true) || engine.queryUrl.startsWith("http://", true))
}
@Composable
fun SearchEngineManagementPanel(
    context: Context,
    engines: List<SearchProvider>,
    selectedName: String,
    onEnginesChanged: (List<SearchProvider>) -> Unit,
    onSelectionChanged: (SearchProvider) -> Unit
) {
    var addingEngine by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SearchProvider?>(null) }
    var message by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun saveChanges(updated: List<SearchProvider>, requestedSelection: String = selectedName) {
        val selected = updated.firstOrNull { it.name == requestedSelection && it.enabled && it.available != false }
            ?: updated.firstOrNull { it.enabled && it.available != false } ?: updated.first()
        SearchEngineStore.save(context, updated, selected.name)
        onEnginesChanged(updated)
        onSelectionChanged(selected)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("\u641c\u7d22\u5f15\u64ce", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = {
                if (!refreshing) scope.launch {
                    refreshing = true
                    try {
                        val queries = HistoryStore.read(context, "\u641c\u7d22").map { it.title }
                        val checked = withContext(Dispatchers.IO) {
                            coroutineScope {
                                engines.map { engine -> async { engine to SearchEngineAvailability.check(engine, queries) } }.awaitAll()
                            }
                        }
                        val updated = checked.map { (engine, result) ->
                            engine.copy(
                                enabled = SearchEngineRefreshPolicy.enabledAfterCheck(engine.enabled, result.available),
                                available = result.available,
                                checkMessage = result.message
                            )
                        }
                        val selected = updated.firstOrNull { it.name == selectedName && it.enabled && it.available != false }
                            ?: updated.firstOrNull { it.enabled && it.available != false }
                            ?: updated.first()
                        SearchEngineStore.save(context, updated, selected.name)
                        onEnginesChanged(updated)
                        onSelectionChanged(selected)
                        message = "\u5df2\u5237\u65b0 ${updated.size} \u4e2a\u641c\u7d22\u5f15\u64ce"
                    } finally {
                        refreshing = false
                    }
                }
            }, enabled = engines.isNotEmpty() && !refreshing) {
                if (refreshing) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Refresh, "\u5237\u65b0\u6240\u6709\u641c\u7d22\u5f15\u64ce")
            }
        }
        engines.forEach { engine ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f).clickable(enabled = engine.enabled && engine.available != false) {
                            SearchEngineStore.select(context, engine)
                            onSelectionChanged(engine)
                        }.padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(if (engine.name == selectedName) "\u5f53\u524d\uff1a${engine.name}" else engine.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(engine.homepage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        if (engine.checkMessage.isNotBlank()) Text(
                            engine.checkMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (engine.available == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2
                        )
                    }
                    Switch(engine.enabled, { enabled ->
                        val updated = engines.map { row -> if (row == engine) row.copy(enabled = enabled) else row }
                        saveChanges(updated)
                    }, enabled = !refreshing)
                    IconButton(onClick = { editing = engine; addingEngine = false }) { Icon(Icons.Default.Edit, "\u7f16\u8f91 ${engine.name}") }
                    IconButton(onClick = {
                        if (engines.size <= 1) message = "\u81f3\u5c11\u4fdd\u7559\u4e00\u4e2a\u641c\u7d22\u5f15\u64ce"
                        else {
                            val updated = engines.filterNot { it == engine }
                            saveChanges(updated)
                            message = ""
                        }
                    }) { Icon(Icons.Default.Delete, "\u5220\u9664 ${engine.name}") }
                }
            }
        }
        OmniActionButton(
            onClick = {
                if (engines.size >= 20) message = "\u6700\u591a\u53ea\u80fd\u914d\u7f6e 20 \u4e2a\u641c\u7d22\u5f15\u64ce"
                else { addingEngine = true; message = "" }
            },
            modifier = Modifier.fillMaxWidth()
            ) { Text("\u6dfb\u52a0\u641c\u7d22\u5f15\u64ce\uff08${engines.size}/20\uff09") }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }

    if (addingEngine || editing != null) {
        val original = editing
        EngineEditorDialog(
            initial = original,
            onDismiss = { addingEngine = false; editing = null },
            onSave = { updatedEngine ->
                val duplicate = engines.any {
                    it.name.equals(updatedEngine.name, ignoreCase = true) &&
                        (original == null || it != original)
                }
                if (duplicate) message = "\u641c\u7d22\u5f15\u64ce\u540d\u79f0\u4e0d\u80fd\u91cd\u590d"
                else {
                    val updated = if (original == null) engines + updatedEngine
                    else engines.map { if (it == original) updatedEngine else it }
                    val requestedSelection = if (selectedName == original?.name) updatedEngine.name else selectedName
                    saveChanges(updated, requestedSelection)
                    addingEngine = false
                    editing = null
                    message = ""
                }
            },
            onError = { message = it }
        )
    }
}

class SearchEngineSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useDarkSystemBarIconsOnEdgeToEdge()
        val prefs = SettingsStore.prefs(this)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF087F79))) {
                var engines by remember { mutableStateOf(SearchEngineStore.load(this@SearchEngineSettingsActivity)) }
                var selectedName by remember {
                    mutableStateOf(
                        SearchEngineStore.selectable(this@SearchEngineSettingsActivity, engines)
                            .firstOrNull { it.name == prefs.getString("search-name", null) }?.name
                            ?: SearchEngineStore.selectable(this@SearchEngineSettingsActivity, engines).firstOrNull()?.name.orEmpty()
                    )
                }
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "\u8fd4\u56de\u641c\u7d22\u5f15\u64ce\u7ba1\u7406")
                        }
                        Text("\u641c\u7d22\u5f15\u64ce", style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        SearchEngineManagementPanel(
                            context = this@SearchEngineSettingsActivity,
                            engines = engines,
                            selectedName = selectedName,
                            onEnginesChanged = { engines = it },
                            onSelectionChanged = { selectedName = it.name }
                        )
                    }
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
        title = { Text(if (initial == null) "\u6dfb\u52a0\u641c\u7d22\u5f15\u64ce" else "\u7f16\u8f91\u641c\u7d22\u5f15\u64ce") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("\u540d\u79f0") }, singleLine = true)
            OutlinedTextField(homepage, { homepage = it }, label = { Text("\u7f51\u7ad9\u5730\u5740") }, singleLine = true)
            OutlinedTextField(query, { query = it }, label = { Text("\u641c\u7d22\u5730\u5740\u6a21\u677f\uff08\u53ef\u9009\uff0c%s \u4ee3\u8868\u5173\u952e\u8bcd\uff09") }, minLines = 2)
        } },
        confirmButton = { TextButton(onClick = {
            val engine = SearchProvider(name.trim(), homepage.trim(), query.trim().ifBlank { null })
            runCatching { require(engine.name.isNotBlank()) { "\u641c\u7d22\u5f15\u64ce\u540d\u79f0\u4e0d\u80fd\u4e3a\u7a7a" }; SearchEngineStore.saveValidation(engine) }
                .onSuccess { onSave(engine) }.onFailure { onError(it.message ?: "\u641c\u7d22\u5f15\u64ce\u4fe1\u606f\u65e0\u6548") }
        }, enabled = name.isNotBlank()) { Text("\u4fdd\u5b58") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("\u53d6\u6d88") } }
    )
}
