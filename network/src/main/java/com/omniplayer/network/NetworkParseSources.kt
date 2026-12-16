package com.omniplayer.network

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import com.omniplayer.core.config.FeatureConfigAdapter
import com.omniplayer.core.config.FeatureConfigStore
import com.omniplayer.network.model.NetworkSite
import java.net.URI
import java.net.URLEncoder

enum class ParseKind { CLOUD, JSON_API, WEB_PAGE }

data class NetworkParseSource(
    val id: String,
    val name: String,
    val kind: ParseKind,
    val endpoint: String,
    val enabled: Boolean = true
) {
    fun pageUrl(target: String): String = endpoint.replace("{url}", URLEncoder.encode(target, "UTF-8"))

    fun apiUrl(title: String, episode: String): String = endpoint
        .replace("{title}", URLEncoder.encode(title, "UTF-8"))
        .replace("{episode}", URLEncoder.encode(episode, "UTF-8"))
}

object NetworkParseSources {
    private const val CONFIG_ASSET = "features/network/parse-sources.json"
    @Volatile private var configuredDefaults: List<NetworkParseSource> = emptyList()
    private val sourceFallbacks = listOf(
        NetworkParseSource("cloud-wsyzy", "无损云解析", ParseKind.CLOUD, NetworkCloudLibrary.SITE),
        NetworkParseSource("jx-aibox", "臻享解析", ParseKind.WEB_PAGE, "https://aibox.eu.org/?url={url}"),
        NetworkParseSource("jx-lxyy", "LX解析", ParseKind.WEB_PAGE, "https://jx.lxyy.club/index.php?url={url}"),
        NetworkParseSource("jx-qige", "七哥解析", ParseKind.WEB_PAGE, "https://jx.202617.xyz/tv.php?url={url}"),
        NetworkParseSource("jx-txnq", "TXNP解析", ParseKind.WEB_PAGE, "https://bfq.txnp.cn/player?url={url}"),
        NetworkParseSource("jx-789", "789解析", ParseKind.WEB_PAGE, "https://jiexi.789jiexi.com/?url={url}"),
        NetworkParseSource("jx-bingdou", "冰豆解析", ParseKind.WEB_PAGE, "https://bd.jx.cn/?url={url}"),
        NetworkParseSource("jx-qilin", "麒麟解析", ParseKind.WEB_PAGE, "https://free.maccms.xyz/?url={url}")
    )
    val defaults: List<NetworkParseSource> get() = configuredDefaults.ifEmpty { sourceFallbacks }

    fun initialize(context: Context) {
        configuredDefaults = FeatureConfigStore.loadBundled(context, CONFIG_ASSET, "sources", sourceAdapter())
    }

    /** 与油猴脚本 video_vip 的 videoParseList 完全一致的 8 个内置解析源。 */

    fun load(context: Context): List<NetworkParseSource> {
        initialize(context)
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return defaults
        val saved = FeatureConfigStore.loadSaved(context, PREFS, KEY, sourceAdapter()) ?: return defaults
        if (saved.isEmpty()) return defaults
        // 老版本已保存过解析源时补入内置的「无损云解析」（对应脚本的一次性索引迁移）。
        return if (saved.any { it.kind == ParseKind.CLOUD }) saved
        else listOf(defaults.first()) + saved
    }

    fun save(context: Context, sources: List<NetworkParseSource>) {
        FeatureConfigStore.save(context, PREFS, KEY, sources, sourceAdapter())

    }

    fun enabled(context: Context): List<NetworkParseSource> = load(context).filter { it.enabled }

    internal fun choicesForSite(sources: List<NetworkParseSource>, site: NetworkSite): List<NetworkParseSource> =
        if (site.parserKinds.isEmpty()) sources else sources.filter { it.kind.name in site.parserKinds }

    internal fun choicesForSite(sources: List<NetworkParseSource>, siteId: String): List<NetworkParseSource> =
        NetworkSites.defaults.firstOrNull { it.id == siteId }?.let { choicesForSite(sources, it) } ?: sources

    internal fun choiceLabel(site: NetworkSite, index: Int, source: NetworkParseSource): String =
        site.parserChoicePrefix.takeIf(String::isNotBlank)?.let { "$it$index ${source.name}" }
            ?: lineLabel(index, source.name)

    internal fun choiceLabel(siteId: String, index: Int, source: NetworkParseSource): String =
        NetworkSites.defaults.firstOrNull { it.id == siteId }?.let { choiceLabel(it, index, source) }
            ?: "线路${index + 1} 路 ${source.name}"

    fun pageUrl(context: Context, id: String, episodeUrl: String): String? =
        enabled(context).firstOrNull { it.id == id && it.kind == ParseKind.WEB_PAGE }?.pageUrl(episodeUrl)

    /** Try a manually chosen web parser first, then continue through the enabled fallbacks. */
    fun fallbackWebPages(context: Context, episodeUrl: String, siteId: String = ""): List<String> {
        val preferredIds = siteId.takeIf(String::isNotBlank)
            ?.let(::defaultPreferredSourceIds)
            .orEmpty()
        return fallbackWebPages(enabled(context), selected(context), hasExplicitSelection(context), episodeUrl, preferredIds)
    }

    internal fun defaultPreferredSourceIds(siteId: String): List<String> =
        NetworkSites.defaults.firstOrNull { it.id == siteId }?.preferredParserIds.orEmpty()

    internal fun defaultPreferredSourceId(siteId: String): String? = defaultPreferredSourceIds(siteId).firstOrNull()

    internal fun fallbackWebPages(
        sources: List<NetworkParseSource>,
        selectedId: String,
        explicitSelection: Boolean,
        episodeUrl: String,
        preferredSourceId: String = ""
    ): List<String> = fallbackWebPages(
        sources, selectedId, explicitSelection, episodeUrl,
        listOfNotNull(preferredSourceId.takeIf(String::isNotBlank))
    )

    internal fun fallbackWebPages(
        sources: List<NetworkParseSource>,
        selectedId: String,
        explicitSelection: Boolean,
        episodeUrl: String,
        preferredSourceIds: List<String>
    ): List<String> {
        val available = sources.filter { it.enabled && it.kind == ParseKind.WEB_PAGE }
        val selected = available.firstOrNull { explicitSelection && it.id == selectedId }
        val preferred = preferredSourceIds.mapNotNull { id -> available.firstOrNull { it.id == id } }.distinctBy { it.id }
        val ordered = if (selected != null) {
            listOf(selected) + available.filterNot { it.id == selected.id }
        } else {
            val preferredIds = preferred.mapTo(hashSetOf()) { it.id }
            preferred + available.filterNot { it.id in preferredIds }
        }
        return ordered.map { it.pageUrl(episodeUrl) }
            .filter { address -> runCatching {
                URI(address).let { it.scheme in setOf("http", "https") && !it.host.isNullOrBlank() }
            }.getOrDefault(false) }
            .distinct()
    }

    internal fun lineLabel(index: Int, sourceName: String): String = "线路${index + 1} · $sourceName"

    internal fun attemptNumber(attemptedPages: List<String>, parserUrl: String): Int =
        attemptedPages.indexOf(parserUrl).takeIf { it >= 0 }?.plus(1) ?: 1

    fun lineNumberForPage(context: Context, episodeUrl: String, parserUrl: String, siteId: String = ""): Int =
        fallbackWebPages(context, episodeUrl, siteId).indexOf(parserUrl).takeIf { it >= 0 }?.plus(1) ?: 0

    /** 当前解析页对应的“线路N · 解析源名称”，无法匹配时返回空串。 */
    fun labelForPage(context: Context, episodeUrl: String, parserUrl: String, siteId: String = ""): String {
        val pages = fallbackWebPages(context, episodeUrl, siteId)
        val attempt = pages.indexOf(parserUrl)
        if (attempt < 0) return ""
        val source = enabled(context).firstOrNull { it.kind == ParseKind.WEB_PAGE && it.pageUrl(episodeUrl) == parserUrl }
            ?: return ""
        return lineLabel(attempt, source.name)
    }

    fun sourceForPage(context: Context, episodeUrl: String, parserUrl: String): NetworkParseSource? =
        enabled(context).firstOrNull { it.kind == ParseKind.WEB_PAGE && it.pageUrl(episodeUrl) == parserUrl }

    fun selected(context: Context): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SELECTED, null)
        return enabled(context).firstOrNull { it.id == saved }?.id ?: enabled(context).firstOrNull()?.id.orEmpty()
    }

    fun hasExplicitSelection(context: Context): Boolean = context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_USER_SELECTED, false)

    fun explicitlySelectedId(context: Context): String? {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!preferences.getBoolean(KEY_USER_SELECTED, false)) return null
        val savedId = preferences.getString(KEY_SELECTED, null) ?: return null
        return enabled(context).firstOrNull { it.id == savedId }?.id
    }

    fun setAutomatic(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_SELECTED).putBoolean(KEY_USER_SELECTED, false).apply()
    }

    fun select(context: Context, id: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED, id).putBoolean(KEY_USER_SELECTED, true).apply()
    }

    fun nextId(): String = "parse-${System.currentTimeMillis()}"

    /** 批量导入解析源；支持 JSON 数组或每行“名称|类型|地址”。返回新增数量。 */
    fun importFromText(context: Context, text: String): Int {
        val imported = parseImported(text)
        if (imported.isEmpty()) return 0
        val current = load(context)
        val merged = (current + imported).distinctBy { it.endpoint.trim().trimEnd('&') }
        save(context, merged)
        if (selected(context).isBlank()) merged.firstOrNull()?.let { select(context, it.id) }
        return merged.size - current.size
    }

    internal fun parseImported(text: String): List<NetworkParseSource> {
        val raw = text.trim()
        if (raw.isBlank()) return emptyList()
        if (raw.startsWith("[")) return parseImportedJson(raw)
        val base = System.nanoTime()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapIndexedNotNull { index, line ->
                val parts = line.split('|', '\t').map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.size != 2 && parts.size < 3) return@mapIndexedNotNull null
                val name = parts[0]
                val hint = if (parts.size >= 3) parts[1] else ""
                val endpoint = normalizeEndpoint(if (parts.size >= 3) parts[2] else parts[1])
                buildSource("import-$base-$index", name, hint, endpoint, true)
            }
            .distinctBy { it.endpoint }
            .toList()
    }

    private fun parseImportedJson(raw: String): List<NetworkParseSource> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val base = System.nanoTime()
        return (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            val endpoint = normalizeEndpoint(
                row.optString("endpoint").ifBlank { row.optString("url").ifBlank { row.optString("api") } }
            )
            buildSource(
                "import-$base-$index",
                row.optString("name"),
                row.optString("kind"),
                endpoint,
                row.optBoolean("enabled", true)
            )
        }.distinctBy { it.endpoint }
    }

    private fun buildSource(id: String, name: String, hint: String, endpoint: String, enabled: Boolean): NetworkParseSource? {
        if (endpoint.isBlank()) return null
        val kind = when {
            hint.contains("json", true) || hint.contains("api", true) || hint.contains("库") -> ParseKind.JSON_API
            hint.contains("web", true) || hint.contains("页") -> ParseKind.WEB_PAGE
            endpoint.contains("{title}") || endpoint.contains("{episode}") -> ParseKind.JSON_API
            else -> ParseKind.WEB_PAGE
        }
        if (kind == ParseKind.JSON_API && !endpoint.contains("{title}") && !endpoint.contains("{episode}")) return null
        if (kind == ParseKind.WEB_PAGE && !endpoint.contains("{url}")) return null
        return NetworkParseSource(id, name.ifBlank { hostOf(endpoint) }, kind, endpoint, enabled)
    }

    private fun normalizeEndpoint(value: String): String {
        val trimmed = value.trim()
        if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return ""
        return when {
            trimmed.contains("{url}") || trimmed.contains("{title}") || trimmed.contains("{episode}") -> trimmed
            trimmed.contains("?url=") || trimmed.endsWith("url=") -> trimmed.trimEnd('&') + "{url}"
            else -> trimmed
        }
    }

    private fun hostOf(endpoint: String): String =
        runCatching { URI(endpoint.replace("{url}", "").replace("{title}", "").replace("{episode}", "")).host }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "解析源"

    private fun sourceAdapter() = object : FeatureConfigAdapter<NetworkParseSource> {
        override fun decode(row: JSONObject): NetworkParseSource? {
            val kind = runCatching { ParseKind.valueOf(row.optString("kind")) }.getOrNull() ?: return null
            val source = NetworkParseSource(row.optString("id"), row.optString("name"), kind, row.optString("endpoint"), row.optBoolean("enabled", true))
            return source.takeIf { it.id.isNotBlank() && it.name.isNotBlank() && (it.endpoint.startsWith("http://", true) || it.endpoint.startsWith("https://", true)) }
        }

        override fun encode(value: NetworkParseSource): JSONObject = JSONObject()
            .put("id", value.id).put("name", value.name).put("kind", value.kind.name)
            .put("endpoint", value.endpoint).put("enabled", value.enabled)
    }
    private const val PREFS = "network-parse-sources"
    private const val KEY = "sources"
    private const val KEY_SELECTED = "selected"
    private const val KEY_USER_SELECTED = "user-selected"
}
