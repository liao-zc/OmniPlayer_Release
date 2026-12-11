package com.omniplayer.network

import com.omniplayer.network.model.*

import android.content.Context
import android.net.Uri
import com.omniplayer.core.SettingsStore
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object NetworkSites {
    val defaults = listOf(
        NetworkSite("youku", "优酷", "https://youku.com/", "https://so.youku.com/search_video/q_{query}"),
        NetworkSite("iqiyi", "爱奇艺", "https://www.iqiyi.com/", "https://so.iqiyi.com/so/q_{query}"),
        NetworkSite("tencent", "腾讯视频", "https://v.qq.com/", "https://v.qq.com/x/search/?q={query}"),
        NetworkSite("mango", "芒果TV", "https://www.mgtv.com/", "https://so.mgtv.com/so?k={query}"),
        NetworkSite("bilibili", "哔哩哔哩", "https://www.bilibili.com/", "https://search.bilibili.com/all?keyword={query}"),
        NetworkSite("wsyzy", "全网视频", "https://go.88lin.eu.org/vip/", "https://go.88lin.eu.org/vip/?q={query}")
    ).sortedBy { if (it.id == "wsyzy") 0 else 1 }

    fun load(context: Context): List<NetworkSite> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SITES, null)
        if (raw == null) {
            prefs.edit().putBoolean(KEY_WSYZY_MIGRATED, true).apply()
            return defaults
        }
        val storedSites = runCatching {
            val json = JSONArray(raw)
            (0 until json.length()).map { i -> json.getJSONObject(i).toSite() }
                .filterNot { it.id == "1905" || it.id == "ixigua" }
                .filter { it.id.isNotBlank() && it.isHttp(it.homepage) && it.isHttp(it.searchTemplate.replace("{query}", "test")) }
        }.getOrDefault(defaults)
        val defaultWsyzySite = defaults.first { it.id == "wsyzy" }
        val canonicalSites = storedSites.map { site ->
            if (site.id == defaultWsyzySite.id) site.copy(
                name = defaultWsyzySite.name,
                homepage = defaultWsyzySite.homepage,
                searchTemplate = defaultWsyzySite.searchTemplate
            ) else site
        }
        val orderedSites = canonicalSites.sortedBy { if (it.id == "wsyzy") 0 else 1 }
        if (!prefs.getBoolean(KEY_WSYZY_MIGRATED, false)) {
            val upgraded = (orderedSites + defaults.first { it.id == "wsyzy" })
                .distinctBy { it.id }
                .sortedBy { if (it.id == "wsyzy") 0 else 1 }
            save(context, upgraded)
            prefs.edit().putBoolean(KEY_WSYZY_MIGRATED, true).apply()
            return upgraded
        }
        if (orderedSites != storedSites) save(context, orderedSites)
        return orderedSites
    }

    fun save(context: Context, sites: List<NetworkSite>) {
        val json = JSONArray()
        sites.forEach { site -> json.put(JSONObject().put("id", site.id).put("name", site.name).put("home", site.homepage).put("search", site.searchTemplate).put("enabled", site.enabled)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SITES, json.toString()).apply()
    }

    fun selected(context: Context): String {
        val enabled = load(context).filter { it.enabled }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_DEFAULT_WSYZY_MIGRATED, false)) {
            val defaultSite = enabled.firstOrNull { it.id == "wsyzy" }
            prefs.edit()
                .putBoolean(KEY_DEFAULT_WSYZY_MIGRATED, true)
                .putString(KEY_SELECTED, defaultSite?.id ?: prefs.getString(KEY_SELECTED, null))
                .apply()
        }
        val saved = prefs.getString(KEY_SELECTED, null)
        return enabled.firstOrNull { it.id == saved }?.id ?: enabled.firstOrNull()?.id ?: defaults.first().id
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

    private fun JSONObject.toSite() = NetworkSite(getString("id"), getString("name"), getString("home"), getString("search"), optBoolean("enabled", true))
    private fun NetworkSite.isHttp(value: String): Boolean = value.startsWith("https://", true) || value.startsWith("http://", true)
    private const val PREFS = "network-player-settings"
    private const val KEY_SITES = "sites"
    private const val KEY_SELECTED = "selected-site"
    private const val KEY_HISTORY = "search-history"
    private const val KEY_DOWNLOAD_PATH = "download-path"
    private const val KEY_WSYZY_MIGRATED = "wsyzy-site-migrated"
    private const val KEY_DEFAULT_WSYZY_MIGRATED = "wsyzy-default-site-migrated"
}
