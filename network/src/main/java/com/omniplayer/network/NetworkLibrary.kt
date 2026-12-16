package com.omniplayer.network

import com.omniplayer.network.model.*
import com.omniplayer.core.storage.JsonRecordStore

import android.content.Context
import org.json.JSONObject

object NetworkLibrary {
    private const val PREFS = "network-player-library"
    const val PLAYLIST_KEY = "playlist"
    const val FAVORITES_KEY = "favorites"
    const val HISTORY_KEY = "history"

    fun playlist(context: Context): List<NetworkRecord> = read(context, PLAYLIST_KEY)
    fun favorites(context: Context): List<NetworkRecord> = read(context, FAVORITES_KEY)
    fun history(context: Context): List<NetworkRecord> = read(context, HISTORY_KEY)
    fun addToPlaylist(context: Context, row: NetworkRecord) = store(context).upsert(PLAYLIST_KEY, row.toJson(), { it.optString("url") })
    fun addFavorite(context: Context, row: NetworkRecord) = store(context).upsert(FAVORITES_KEY, row.toJson(), { it.optString("url") })
    fun recordHistory(context: Context, row: NetworkRecord) = store(context).upsert(HISTORY_KEY, row.toJson(), { it.optString("url") }, limit = 100)
    fun updateProgress(context: Context, url: String, position: Long, duration: Long) {
        val old = history(context).firstOrNull { it.url == url } ?: return
        recordHistory(context, old.copy(positionMs = position, durationMs = duration, updatedAt = System.currentTimeMillis()))
    }
    fun remove(context: Context, list: String, id: String) = store(context).remove(list, id) { it.optString("id") }
    fun clear(context: Context, list: String) = store(context).clear(list)

    private fun read(context: Context, key: String): List<NetworkRecord> = store(context).read(key).mapNotNull { row -> runCatching {
        NetworkRecord(row.getString("id"), row.getString("title"), row.getString("url"), row.getString("site"), row.optString("poster"), row.optLong("position"), row.optLong("duration"), row.optLong("time"))
    }.getOrNull() }

    private fun store(context: Context) = JsonRecordStore(context, PREFS)

    private fun NetworkRecord.toJson() = JSONObject().put("id", id).put("title", title).put("url", url).put("site", siteName)
        .put("poster", poster).put("position", positionMs).put("duration", durationMs).put("time", updatedAt)
}
