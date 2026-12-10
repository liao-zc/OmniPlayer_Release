package com.omniplayer.movie

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class MovieRecord(
    val id: String,
    val title: String,
    val url: String,
    val sourceName: String,
    val poster: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis()
)

/** Per-feature history, favorites, and watch-later list. Does not read network-player storage. */
object MovieLibrary {
    const val PLAYLIST_KEY = "playlist"
    const val FAVORITES_KEY = "favorites"
    const val HISTORY_KEY = "history"
    private const val PREFS = "movie-player-library"

    fun playlist(context: Context) = read(context, PLAYLIST_KEY)
    fun favorites(context: Context) = read(context, FAVORITES_KEY)
    fun history(context: Context) = read(context, HISTORY_KEY)
    fun addToPlaylist(context: Context, row: MovieRecord) = add(context, PLAYLIST_KEY, row)
    fun addFavorite(context: Context, row: MovieRecord) = add(context, FAVORITES_KEY, row)
    fun addHistory(context: Context, row: MovieRecord) = add(context, HISTORY_KEY, row)
    fun remove(context: Context, key: String, id: String) = write(context, key, read(context, key).filterNot { it.id == id })

    private fun add(context: Context, key: String, row: MovieRecord) {
        val old = read(context, key)
        val limit = if (key == HISTORY_KEY) 100 else 200
        write(context, key, (listOf(row) + old.filterNot { it.id == row.id }).take(limit))
    }

    private fun read(context: Context, key: String): List<MovieRecord> = runCatching {
        val rows = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "[]"))
        (0 until rows.length()).map { i ->
            rows.getJSONObject(i).let { row ->
                MovieRecord(row.getString("id"), row.getString("title"), row.getString("url"), row.getString("source"),
                    row.optString("poster"), row.optLong("position"), row.optLong("duration"), row.optLong("time"))
            }
        }
    }.getOrDefault(emptyList())

    private fun write(context: Context, key: String, values: List<MovieRecord>) {
        val rows = JSONArray()
        values.forEach { row ->
            rows.put(JSONObject().put("id", row.id).put("title", row.title).put("url", row.url).put("source", row.sourceName)
                .put("poster", row.poster).put("position", row.positionMs).put("duration", row.durationMs).put("time", row.updatedAt))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, rows.toString()).apply()
    }
}
