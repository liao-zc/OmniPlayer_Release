package com.omniplayer.network

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class NetworkRecord(
    val id: String,
    val title: String,
    val url: String,
    val siteName: String,
    val poster: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

object NetworkLibrary {
    private const val PREFS = "network-player-library"
    const val PLAYLIST_KEY = "playlist"
    const val FAVORITES_KEY = "favorites"
    const val HISTORY_KEY = "history"

    fun playlist(context: Context): List<NetworkRecord> = read(context, PLAYLIST_KEY)
    fun favorites(context: Context): List<NetworkRecord> = read(context, FAVORITES_KEY)
    fun history(context: Context): List<NetworkRecord> = read(context, HISTORY_KEY)
    fun addToPlaylist(context: Context, row: NetworkRecord) = write(context, PLAYLIST_KEY, listOf(row) + playlist(context).filterNot { it.url == row.url })
    fun addFavorite(context: Context, row: NetworkRecord) = write(context, FAVORITES_KEY, listOf(row) + favorites(context).filterNot { it.url == row.url })
    fun recordHistory(context: Context, row: NetworkRecord) = write(context, HISTORY_KEY, listOf(row) + history(context).filterNot { it.url == row.url }.take(99))
    fun updateProgress(context: Context, url: String, position: Long, duration: Long) {
        val old = history(context).firstOrNull { it.url == url } ?: return
        recordHistory(context, old.copy(positionMs = position, durationMs = duration, updatedAt = System.currentTimeMillis()))
    }
    fun remove(context: Context, list: String, id: String) = write(context, list, read(context, list).filterNot { it.id == id })
    fun clear(context: Context, list: String) = write(context, list, emptyList())

    private fun read(context: Context, key: String): List<NetworkRecord> = runCatching {
        val rows = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "[]"))
        (0 until rows.length()).map { i -> rows.getJSONObject(i).let { row ->
            NetworkRecord(row.getString("id"), row.getString("title"), row.getString("url"), row.getString("site"), row.optString("poster"), row.optLong("position"), row.optLong("duration"), row.optLong("time"))
        } }
    }.getOrDefault(emptyList())

    private fun write(context: Context, key: String, values: List<NetworkRecord>) {
        val rows = JSONArray()
        values.take(if (key == HISTORY_KEY) 100 else 200).forEach { item ->
            rows.put(JSONObject().put("id", item.id).put("title", item.title).put("url", item.url).put("site", item.siteName)
                .put("poster", item.poster).put("position", item.positionMs).put("duration", item.durationMs).put("time", item.updatedAt))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, rows.toString()).apply()
    }
}
