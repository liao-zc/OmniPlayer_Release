package com.omniplayer.settings

import android.content.Context
import com.omniplayer.core.config.FeatureConfigAdapter
import com.omniplayer.core.config.FeatureConfigStore
import org.json.JSONObject

data class SettingsSectionDefinition(
    val id: String,
    val title: String,
    val icon: String,
    val route: String
)

object SettingsCatalog {
    private const val ASSET = "settings/catalog.json"

    fun sections(context: Context): List<SettingsSectionDefinition> = FeatureConfigStore.loadBundled(
        context, ASSET, "sections", object : FeatureConfigAdapter<SettingsSectionDefinition> {
            override fun decode(row: JSONObject): SettingsSectionDefinition? {
                val item = SettingsSectionDefinition(
                    row.optString("id"), row.optString("title"), row.optString("icon"), row.optString("route")
                )
                return item.takeIf { it.id.isNotBlank() && it.title.isNotBlank() && it.route in setOf("feature", "section") }
            }

            override fun encode(value: SettingsSectionDefinition): JSONObject = JSONObject()
                .put("id", value.id).put("title", value.title).put("icon", value.icon).put("route", value.route)
        }
    )

    fun defaultBoolean(context: Context, key: String, fallback: Boolean): Boolean = runCatching {
        FeatureConfigStore.readObject(context, ASSET).optJSONObject("globalDefaults")?.optBoolean(key, fallback) ?: fallback
    }.getOrDefault(fallback)

    fun defaultInt(context: Context, key: String, fallback: Int): Int = runCatching {
        FeatureConfigStore.readObject(context, ASSET).optJSONObject("globalDefaults")?.optInt(key, fallback) ?: fallback
    }.getOrDefault(fallback)

    fun defaultString(context: Context, key: String, fallback: String): String = runCatching {
        FeatureConfigStore.readObject(context, ASSET).optJSONObject("globalDefaults")?.optString(key, fallback) ?: fallback
    }.getOrDefault(fallback)
}
