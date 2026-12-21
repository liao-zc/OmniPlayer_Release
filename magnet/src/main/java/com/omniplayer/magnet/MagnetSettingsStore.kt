package com.omniplayer.magnet

import android.content.Context
import android.content.SharedPreferences
import com.omniplayer.core.SettingsStore
import org.json.JSONObject

/** Keeps Magnet-owned options and records out of App-wide preferences. */
object MagnetSettingsStore {
    const val FILE = "magnet-settings"
    private const val MIGRATED = "legacy-player-settings-migrated-v1"

    fun prefs(context: Context): SharedPreferences {
        val target = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (target.getBoolean(MIGRATED, false)) return target
        synchronized(this) {
            if (target.getBoolean(MIGRATED, false)) return target
            val global = SettingsStore.prefs(context)
            val editor = target.edit()
            val migratedKeys = mutableListOf<String>()
            global.all.forEach { (key, value) ->
                if (!isMagnetKey(key)) return@forEach
                when (value) {
                    is String -> if (!target.contains(key)) editor.putString(key, value)
                    is Boolean -> if (!target.contains(key)) editor.putBoolean(key, value)
                    is Int -> if (!target.contains(key)) editor.putInt(key, value)
                    is Long -> if (!target.contains(key)) editor.putLong(key, value)
                    is Float -> if (!target.contains(key)) editor.putFloat(key, value)
                    is Set<*> -> if (!target.contains(key)) editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
                migratedKeys += key
            }
            if (!editor.putBoolean(MIGRATED, true).commit()) return target
            if (migratedKeys.isNotEmpty()) global.edit().also { cleanup ->
                migratedKeys.forEach(cleanup::remove)
            }.commit()
        }
        return target
    }

    fun searchSession(context: Context): JSONObject? = runCatching {
        val raw = context.getSharedPreferences("magnet-search-session", Context.MODE_PRIVATE)
            .getString("active-results", null) ?: return null
        JSONObject(raw)
    }.getOrNull()

    fun saveSearchSession(context: Context, snapshot: JSONObject) {
        context.getSharedPreferences("magnet-search-session", Context.MODE_PRIVATE)
            .edit().putString("active-results", snapshot.toString()).apply()
    }

    private fun isMagnetKey(key: String): Boolean = key in setOf(
        "torrent-tasks", "explicitly-deleted-task-ids", "download-entries", "favorite-entries", "playback-entries",
        "search-engines-v1", "search-engine-learned-hosts-v1", "search-engine-names-canonicalized-v1", "search-engine-catalog-revision",
        "search-name", "search-url", "custom-name", "custom-url", "public-trackers", "background-service-stop-reason",
        "download-path", "cache-path", "max-caches"
    ) || key.startsWith("peers-") || key.startsWith("public-trackers-") || key.startsWith("history-")

    fun maxCaches(context: Context): Int = prefs(context).getInt("max-caches", 10).coerceIn(1, 100)
}
