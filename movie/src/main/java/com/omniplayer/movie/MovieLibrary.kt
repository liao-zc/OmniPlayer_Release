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
    val updatedAt: Long = System.currentTimeMillis(),
    val provider: MovieApiProvider? = null,
    val headers: Map<String, String> = emptyMap()
) {
    val recordKey: String get() = "${provider?.key ?: sourceName}|$id"
}

/** Per-feature history, favorites, and watch-later list. Does not read network-player storage. */
object MovieLibrary {
    const val PLAYLIST_KEY = "playlist"
    const val FAVORITES_KEY = "favorites"
    const val HISTORY_KEY = "history"
    private const val PREFS = "movie-player-library"
    private const val SEARCH_HISTORY_KEY = "search-history"

    fun playlist(context: Context) = read(context, PLAYLIST_KEY)
    fun favorites(context: Context) = read(context, FAVORITES_KEY)
    fun history(context: Context) = read(context, HISTORY_KEY)
    fun searchHistory(context: Context): List<String> = runCatching {
        val values = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SEARCH_HISTORY_KEY, "[]"))
        (0 until values.length()).map { values.getString(it) }.filter(String::isNotBlank)
    }.getOrDefault(emptyList())

    fun recordSearch(context: Context, keyword: String) {
        val value = keyword.trim()
        if (value.isBlank()) return
        val values = JSONArray()
        (listOf(value) + searchHistory(context).filterNot { it.equals(value, ignoreCase = true) })
            .take(50).forEach(values::put)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(SEARCH_HISTORY_KEY, values.toString()).apply()
    }

    fun clearSearchHistory(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(SEARCH_HISTORY_KEY).apply()
    }
    fun addToPlaylist(context: Context, row: MovieRecord) = add(context, PLAYLIST_KEY, row)
    fun addFavorite(context: Context, row: MovieRecord) = add(context, FAVORITES_KEY, row)
    fun addHistory(context: Context, row: MovieRecord) = add(context, HISTORY_KEY, row)
    fun updateProgress(context: Context, url: String, positionMs: Long, durationMs: Long) {
        val records = history(context)
        val record = records.firstOrNull { it.url == url } ?: return
        write(context, HISTORY_KEY, records.map {
            if (it.recordKey == record.recordKey) it.copy(positionMs = positionMs, durationMs = durationMs, updatedAt = System.currentTimeMillis()) else it
        })
    }
    fun remove(context: Context, key: String, id: String) = write(context, key, read(context, key).filterNot { it.recordKey == id })
    fun clear(context: Context, key: String) = write(context, key, emptyList())

    private fun add(context: Context, key: String, row: MovieRecord) {
        val old = read(context, key)
        val limit = if (key == HISTORY_KEY) 100 else 200
        write(context, key, (listOf(row) + old.filterNot { it.recordKey == row.recordKey }).take(limit))
    }

    private fun read(context: Context, key: String): List<MovieRecord> = runCatching {
        val rows = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "[]"))
        (0 until rows.length()).map { i ->
            rows.getJSONObject(i).let { row ->
                MovieRecord(row.getString("id"), row.getString("title"), row.getString("url"), row.getString("source"),
                    row.optString("poster"), row.optLong("position"), row.optLong("duration"), row.optLong("time"),
                    row.optJSONObject("provider")?.let { provider ->
                        MovieApiProvider(
                            key = provider.optString("key"),
                            name = provider.optString("name"),
                            api = provider.optString("api"),
                            configUrl = provider.optString("configUrl"),
                            type = provider.optInt("type", 1),
                            extension = provider.optString("extension"),
                            spider = provider.optString("spider"),
                            headers = provider.optJSONObject("headers")?.let { headers -> headers.keys().asSequence().associateWith(headers::optString) }.orEmpty(),
                            searchable = provider.optBoolean("searchable", true)
                        )
                    },
                    row.optJSONObject("headers")?.let { headers -> headers.keys().asSequence().associateWith(headers::optString) }.orEmpty())
            }
        }
    }.getOrDefault(emptyList())

    private fun write(context: Context, key: String, values: List<MovieRecord>) {
        val rows = JSONArray()
        values.forEach { row ->
            val provider = row.provider?.let {
                JSONObject().put("key", it.key).put("name", it.name).put("api", it.api).put("configUrl", it.configUrl)
                    .put("type", it.type).put("extension", it.extension).put("spider", it.spider)
                    .put("headers", JSONObject(it.headers)).put("searchable", it.searchable)
            }
            rows.put(JSONObject().put("id", row.id).put("title", row.title).put("url", row.url).put("source", row.sourceName)
                .put("poster", row.poster).put("position", row.positionMs).put("duration", row.durationMs).put("time", row.updatedAt)
                .put("provider", provider ?: JSONObject.NULL)
                .put("headers", JSONObject(row.headers)))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, rows.toString()).apply()
    }
}
