package com.omniplayer.network

import com.omniplayer.network.model.*

import android.content.Context
import android.net.Uri
import com.omniplayer.core.SettingsStore
import com.omniplayer.core.config.FeatureConfigAdapter
import com.omniplayer.core.config.FeatureConfigStore
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object NetworkSites {
    private const val CONFIG_ASSET = "features/network/sites.json"
    @Volatile private var configuredDefaults: List<NetworkSite> = emptyList()
    private val sourceFallbacks = listOf(
        NetworkSite("wsyzy", "全网视频", "https://go.88lin.eu.org/vip/", "https://go.88lin.eu.org/vip/?q={query}", searchAdapter = "generic", parserKinds = listOf("WEB_PAGE"), parserChoicePrefix = "接口", defaultSelected = true),
        NetworkSite("youku", "优酷", "https://youku.com/", "https://so.youku.com/search_video/q_{query}", searchAdapter = "youku", preferredParserIds = listOf("jx-aibox", "jx-txnq")),
        NetworkSite("iqiyi", "爱奇艺", "https://www.iqiyi.com/", "https://so.iqiyi.com/so/q_{query}", searchAdapter = "iqiyi", preferredParserIds = listOf("jx-bingdou", "jx-txnq", "jx-qilin", "jx-789")),
        NetworkSite("tencent", "腾讯视频", "https://v.qq.com/", "https://v.qq.com/x/search/?q={query}", searchAdapter = "tencent", preferredParserIds = listOf("jx-txnq")),
        NetworkSite("mango", "芒果TV", "https://www.mgtv.com/", "https://so.mgtv.com/so?k={query}", searchAdapter = "mango", preferredParserIds = listOf("jx-789", "jx-txnq", "jx-bingdou", "jx-qilin")),
        NetworkSite("bilibili", "哔哩哔哩", "https://www.bilibili.com/", "https://search.bilibili.com/all?keyword={query}", searchAdapter = "bilibili")
    )
    val defaults: List<NetworkSite> get() = configuredDefaults.ifEmpty { sourceFallbacks }

    fun initialize(context: Context) {
        configuredDefaults = FeatureConfigStore.loadBundled(context, CONFIG_ASSET, "sites", siteAdapter()).sortedByDescending { it.defaultSelected }
    }

    fun load(context: Context): List<NetworkSite> {
        initialize(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SITES, null)
        if (raw == null) {
            prefs.edit().putBoolean(KEY_DEFAULT_SITES_MIGRATED, true).apply()
            return defaults
        }
        val storedSites = runCatching {
            FeatureConfigStore.decodeRows(JSONArray(raw), siteAdapter())
                .filterNot { it.id == "1905" || it.id == "ixigua" }
                .filter { it.id.isNotBlank() && it.isHttp(it.homepage) && it.isHttp(it.searchTemplate.replace("{query}", "test")) }
        }.getOrDefault(defaults)
        val orderedSites = storedSites.sortedByDescending { it.defaultSelected }
        if (!prefs.getBoolean(KEY_DEFAULT_SITES_MIGRATED, prefs.getBoolean("wsyzy-site-migrated", false))) {
            val upgraded = (orderedSites + defaults.filter { default -> default.defaultSelected && orderedSites.none { it.id == default.id } })
                .distinctBy { it.id }
                .sortedByDescending { it.defaultSelected }
            save(context, upgraded)
            prefs.edit().putBoolean(KEY_DEFAULT_SITES_MIGRATED, true).putBoolean("wsyzy-site-migrated", true).apply()
            return upgraded
        }
        if (orderedSites != storedSites) save(context, orderedSites)
        return orderedSites
    }

    fun save(context: Context, sites: List<NetworkSite>) {
        FeatureConfigStore.save(context, PREFS, KEY_SITES, sites, siteAdapter())
    }

    fun selected(context: Context): String {
        val enabled = load(context).filter { it.enabled }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_DEFAULT_SITE_SELECTION_MIGRATED, prefs.getBoolean("wsyzy-default-site-migrated", false))) {
            val defaultSite = enabled.firstOrNull { it.defaultSelected }
            prefs.edit()
                .putBoolean(KEY_DEFAULT_SITE_SELECTION_MIGRATED, true)
                .putBoolean("wsyzy-default-site-migrated", true)
                .putString(KEY_SELECTED, defaultSite?.id ?: prefs.getString(KEY_SELECTED, null))
                .apply()
        }
        val saved = prefs.getString(KEY_SELECTED, null)
        return enabled.firstOrNull { it.id == saved }?.id ?: enabled.firstOrNull()?.id ?: defaults.firstOrNull()?.id.orEmpty()
    }
    fun select(context: Context, id: String) {
        require(load(context).any { it.id == id && it.enabled }) { "所选视频网站不存在或已停用" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SELECTED, id).apply()
    }
    fun downloadPath(context: Context): String {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = preferences.getString(KEY_DOWNLOAD_PATH, null)?.takeIf(String::isNotBlank)
            ?: return com.omniplayer.core.FeatureDownloadDirectories.path(context, "network")
        val migrated = com.omniplayer.core.FeatureDownloadDirectories.migrateLegacyDefault(context, "network", saved)
        if (migrated != saved) {
            preferences.edit().putString(KEY_DOWNLOAD_PATH, migrated).apply()
            com.omniplayer.core.FeatureDownloadDirectories.setPath(context, "network", migrated)
        }
        return migrated
    }
    fun downloadDirectory(context: Context): File = SettingsStore.validateRoot(downloadPath(context))
    fun downloadDirectoryName(context: Context): String {
        val saved = downloadPath(context)
        return if (saved.startsWith("content://")) runCatching {
            DocumentFile.fromTreeUri(context, Uri.parse(saved))?.name
        }.getOrNull() ?: saved else runCatching { File(saved).canonicalPath }.getOrDefault(saved)
    }
    fun setDownloadPath(context: Context, value: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_DOWNLOAD_PATH, value).apply()
        if (!value.isNullOrBlank()) com.omniplayer.core.FeatureDownloadDirectories.setPath(context, "network", value)
    }
    fun addHistory(context: Context, query: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val history = (prefs.getString(KEY_HISTORY, "") ?: "").split('\n').filter { it.isNotBlank() && it != query }
        prefs.edit().putString(KEY_HISTORY, (listOf(query) + history).take(50).joinToString("\n")).apply()
    }
    fun history(context: Context): List<String> = (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HISTORY, "") ?: "").split('\n').filter(String::isNotBlank)
    fun clearHistory(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_HISTORY).apply()

    private fun siteAdapter() = object : FeatureConfigAdapter<NetworkSite> {
        override fun decode(row: JSONObject): NetworkSite? {
            val site = NetworkSite(
                id = row.optString("id"), name = row.optString("name"),
                homepage = row.optString("homepage").ifBlank { row.optString("home") }.ifBlank { configuredDefaults.firstOrNull { it.id == row.optString("id") }?.homepage.orEmpty() },
                searchTemplate = row.optString("searchTemplate").ifBlank { row.optString("search") }.ifBlank { configuredDefaults.firstOrNull { it.id == row.optString("id") }?.searchTemplate.orEmpty() },
                enabled = row.optBoolean("enabled", true),
                searchAdapter = row.optString("searchAdapter").ifBlank { configuredDefaults.firstOrNull { it.id == row.optString("id") }?.searchAdapter ?: "generic" },
                parserKinds = row.optJSONArray("parserKinds").toStringList().ifEmpty { configuredDefaults.firstOrNull { it.id == row.optString("id") }?.parserKinds.orEmpty() },
                parserChoicePrefix = row.optString("parserChoicePrefix").ifBlank { configuredDefaults.firstOrNull { it.id == row.optString("id") }?.parserChoicePrefix.orEmpty() },
                preferredParserIds = row.optJSONArray("preferredParserIds").toStringList().ifEmpty { configuredDefaults.firstOrNull { it.id == row.optString("id") }?.preferredParserIds.orEmpty() },
                defaultSelected = row.optBoolean("defaultSelected", configuredDefaults.firstOrNull { it.id == row.optString("id") }?.defaultSelected ?: false)
            )
            return site.takeIf { it.id.isNotBlank() && it.name.isNotBlank() && it.isHttp(it.homepage) && it.isHttp(it.searchTemplate.replace("{query}", "test")) }
        }

        override fun encode(value: NetworkSite): JSONObject = JSONObject()
            .put("id", value.id).put("name", value.name).put("homepage", value.homepage)
            .put("searchTemplate", value.searchTemplate).put("enabled", value.enabled)
            .put("searchAdapter", value.searchAdapter).put("parserKinds", JSONArray(value.parserKinds))
            .put("parserChoicePrefix", value.parserChoicePrefix).put("preferredParserIds", JSONArray(value.preferredParserIds))
            .put("defaultSelected", value.defaultSelected)
    }

    private fun JSONArray?.toStringList(): List<String> = this?.let { array ->
        (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
    }.orEmpty()
    private fun NetworkSite.isHttp(value: String): Boolean = value.startsWith("https://", true) || value.startsWith("http://", true)
    private const val PREFS = "network-player-settings"
    private const val KEY_SITES = "sites"
    private const val KEY_SELECTED = "selected-site"
    private const val KEY_HISTORY = "search-history"
    private const val KEY_DOWNLOAD_PATH = "download-path"
    private const val KEY_DEFAULT_SITES_MIGRATED = "default-sites-migrated"
    private const val KEY_DEFAULT_SITE_SELECTION_MIGRATED = "default-site-selection-migrated"
}
