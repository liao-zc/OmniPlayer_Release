package com.omniplayer.movie

import android.content.Context
import com.omniplayer.core.config.FeatureConfigAdapter
import com.omniplayer.core.config.FeatureConfigStore
import org.json.JSONArray
import org.json.JSONObject

/** User-managed CMS and TVBox source endpoints. */
data class MovieSource(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val available: Boolean? = null,
    val checkMessage: String = "",
    val defaultSelected: Boolean = false
)

object MovieSources {
    private const val CONFIG_ASSET = "features/movie/sources.json"

    fun presets(context: Context): List<MovieSource> = FeatureConfigStore.loadBundled(
        context, CONFIG_ASSET, "sources", adapter()
    )

    fun load(context: Context): List<MovieSource> {
        val bundled = presets(context)
        return FeatureConfigStore.loadSaved(context, PREFS, KEY, adapter(bundled)) ?: bundled
    }

    private fun adapter(bundledPresets: List<MovieSource> = emptyList()) = object : FeatureConfigAdapter<MovieSource> {
        override fun decode(row: JSONObject): MovieSource? {
            val id = row.optString("id")
            val source = MovieSource(
                id = id,
                name = row.optString("name"),
                url = row.optString("url"),
                enabled = row.optBoolean("enabled", true),
                available = if (row.has("available") && !row.isNull("available")) row.optBoolean("available") else null,
                checkMessage = row.optString("checkMessage"),
                defaultSelected = row.optBoolean(
                    "defaultSelected",
                    bundledPresets.firstOrNull { it.id == id }?.defaultSelected ?: false
                )
            )
            return source.takeIf { it.id.isNotBlank() && it.name.isNotBlank() && isHttp(it.url) }
        }

        override fun encode(value: MovieSource): JSONObject = JSONObject()
            .put("id", value.id).put("name", value.name).put("url", value.url)
            .put("enabled", value.enabled).put("available", value.available ?: JSONObject.NULL)
            .put("checkMessage", value.checkMessage).put("defaultSelected", value.defaultSelected)
    }

    fun save(context: Context, sources: List<MovieSource>) {
        require(sources.map { it.id }.distinct().size == sources.size) { "\u63a5\u53e3\u6e90 ID \u4e0d\u80fd\u91cd\u590d" }
        sources.forEach { source ->
            require(source.name.isNotBlank() && isHttp(source.url)) { "\u63a5\u53e3\u6e90\u540d\u79f0\u6216 HTTP \u5730\u5740\u65e0\u6548" }
        }
        val prefs = context.getSharedPreferences(PREFS, 0)
        FeatureConfigStore.save(context, PREFS, KEY, sources, adapter())
        if (sources.none { it.id == prefs.getString(KEY_SELECTED, null) && it.enabled && it.available != false }) {
            prefs.edit().putString(KEY_SELECTED, sources.firstOrNull { it.enabled && it.available != false }?.id.orEmpty()).apply()
        }
    }

    fun selected(context: Context, sources: List<MovieSource> = load(context)): MovieSource? {
        val selectedId = context.getSharedPreferences(PREFS, 0).getString(KEY_SELECTED, null)
        return sources.firstOrNull { it.enabled && it.available != false && it.id == selectedId }
            ?: sources.firstOrNull { it.enabled && it.available == true }
            ?: sources.firstOrNull { it.enabled && it.available == null && it.defaultSelected }
            ?: sources.firstOrNull { it.enabled && it.available == null }
    }

    fun select(context: Context, id: String) {
        require(load(context).any { it.enabled && it.available != false && it.id == id }) { "\u6240\u9009\u5f71\u89c6\u63a5\u53e3\u6e90\u4e0d\u5b58\u5728\u6216\u5df2\u505c\u7528" }
        context.getSharedPreferences(PREFS, 0).edit().putString(KEY_SELECTED, id).apply()
    }

    private fun isHttp(url: String) = url.startsWith("http://", true) || url.startsWith("https://", true)
    private const val PREFS = "movie-player-settings"
    private const val KEY = "sources"
    private const val KEY_SELECTED = "selected-source"
}
