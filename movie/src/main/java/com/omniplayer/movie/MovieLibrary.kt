package com.omniplayer.movie

import android.content.Context
import com.omniplayer.core.storage.JsonRecordStore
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
    val headers: Map<String, String> = emptyMap(),
    val kind: String = KIND_PLAY
) {
    val recordKey: String get() = "${provider?.key ?: sourceName}|$id"

    companion object {
        const val KIND_SEARCH = "search"
        const val KIND_PLAY = "play"
        const val KIND_DOWNLOAD = "download"
    }
}

fun MovieRecord.toMovieItem(): MovieItem {
    val directMedia = provider == null && kind != MovieRecord.KIND_SEARCH &&
        (url.startsWith("http://", true) || url.startsWith("https://", true))
    return MovieItem(
        id = id,
        title = title,
        poster = poster,
        sourceName = sourceName,
        sourceUrl = url,
        playFrom = if (directMedia) listOf("默认") else emptyList(),
        playUrls = if (directMedia) listOf("直接播放\$$url") else emptyList(),
        provider = provider?.copy(headers = headers.ifEmpty { provider.headers }),
        positionMs = positionMs,
        durationMs = durationMs,
        headers = headers
    )
}

/** Per-feature history, favorites, and watch-later list. Does not read network-player storage. */
object MovieLibrary {
    const val PLAYLIST_KEY = "playlist"
    const val FAVORITES_KEY = "favorites"
    const val HISTORY_KEY = "history"
    const val SEARCH_RECORDS_KEY = "history-search"
    const val DOWNLOAD_RECORDS_KEY = "history-download"
    private const val PREFS = "movie-player-library"
    private const val SEARCH_HISTORY_KEY = "search-history"

    fun playlist(context: Context) = read(context, PLAYLIST_KEY)
    fun favorites(context: Context) = read(context, FAVORITES_KEY)
    fun history(context: Context) = read(context, HISTORY_KEY)
    fun searchRecords(context: Context) = read(context, SEARCH_RECORDS_KEY)
    fun downloadRecords(context: Context) = read(context, DOWNLOAD_RECORDS_KEY)
    fun searchHistory(context: Context): List<String> = runCatching {
        val values = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SEARCH_HISTORY_KEY, "[]"))
        (0 until values.length()).map { values.getString(it) }.filter(String::isNotBlank)
    }.getOrDefault(emptyList())

    fun recordSearch(context: Context, keyword: String, sourceName: String = "") {
        val value = keyword.trim()
        if (value.isBlank()) return
        val values = JSONArray()
        (listOf(value) + searchHistory(context).filterNot { it.equals(value, ignoreCase = true) })
            .take(50).forEach(values::put)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(SEARCH_HISTORY_KEY, values.toString()).apply()
        add(context, SEARCH_RECORDS_KEY, MovieRecord("search:${value.lowercase()}", value, value, sourceName, kind = MovieRecord.KIND_SEARCH))
    }

    fun clearSearchHistory(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(SEARCH_HISTORY_KEY).remove(SEARCH_RECORDS_KEY).apply()
    }
    fun addToPlaylist(context: Context, row: MovieRecord) = add(context, PLAYLIST_KEY, row)
    fun addFavorite(context: Context, row: MovieRecord) = add(context, FAVORITES_KEY, row)
    fun addHistory(context: Context, row: MovieRecord) = add(context, HISTORY_KEY, row.copy(kind = MovieRecord.KIND_PLAY))
    fun addDownloadHistory(context: Context, row: MovieRecord) = add(context, DOWNLOAD_RECORDS_KEY, row.copy(kind = MovieRecord.KIND_DOWNLOAD))
    fun updateProgress(context: Context, url: String, positionMs: Long, durationMs: Long) {
        val records = history(context)
        val record = records.firstOrNull { it.kind == MovieRecord.KIND_PLAY && it.url == url } ?: return
        store(context).write(HISTORY_KEY, records.map {
            if (it.recordKey == record.recordKey) it.copy(positionMs = positionMs, durationMs = durationMs, updatedAt = System.currentTimeMillis()) else it
        }.map { it.toJson() }, limit = 100)
    }
    fun remove(context: Context, key: String, id: String) {
        val rows = read(context, key)
        val removed = rows.firstOrNull { it.recordKey == id }
        store(context).remove(key, id) { row -> "${row.optString("providerKey").ifBlank { row.optString("source") }}|${row.optString("id")}" }
        if (key == SEARCH_RECORDS_KEY && removed != null) removeSearchSuggestion(context, removed.title)
    }

    fun clear(context: Context, key: String) {
        if (key == SEARCH_RECORDS_KEY) clearSearchHistory(context) else store(context).clear(key)
    }

    private fun add(context: Context, key: String, row: MovieRecord) {
        val limit = if (key == HISTORY_KEY) 100 else 200
        store(context).upsert(key, row.toJson(), { item ->
            item.optString("providerKey").ifBlank { item.optString("source") } + "|" + item.optString("id")
        }, limit)
    }

    private fun read(context: Context, key: String): List<MovieRecord> = store(context).read(key).mapNotNull { row -> runCatching {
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
                            javaExtensionJar = provider.optString("spider"),
                            headers = provider.optJSONObject("headers")?.let { headers -> headers.keys().asSequence().associateWith(headers::optString) }.orEmpty(),
                            searchable = provider.optBoolean("searchable", true)
                        )
                    },
                    row.optJSONObject("headers")?.let { headers -> headers.keys().asSequence().associateWith(headers::optString) }.orEmpty())
                    .copy(kind = row.optString("kind", MovieRecord.KIND_PLAY))
    }.getOrNull() }

    private fun store(context: Context) = JsonRecordStore(context, PREFS)

    private fun MovieRecord.toJson(): JSONObject {
        val providerJson = provider?.let {
                JSONObject().put("key", it.key).put("name", it.name).put("api", it.api).put("configUrl", it.configUrl)
                    .put("type", it.type).put("extension", it.extension).put("spider", it.javaExtensionJar)
                    .put("headers", JSONObject(it.headers)).put("searchable", it.searchable)
            }
        return JSONObject().put("id", id).put("title", title).put("url", url).put("source", sourceName)
            .put("poster", poster).put("position", positionMs).put("duration", durationMs).put("time", updatedAt)
            .put("provider", providerJson ?: JSONObject.NULL)
            .put("providerKey", provider?.key.orEmpty()).put("headers", JSONObject(headers)).put("kind", kind)
    }

    private fun removeSearchSuggestion(context: Context, query: String) {
        val values = JSONArray()
        searchHistory(context).filterNot { it.equals(query, ignoreCase = true) }.forEach(values::put)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(SEARCH_HISTORY_KEY, values.toString()).apply()
    }
}
