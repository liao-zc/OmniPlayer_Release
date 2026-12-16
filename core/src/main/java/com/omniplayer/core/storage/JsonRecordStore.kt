package com.omniplayer.core.storage

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Shared JSON record operations. Features own schemas and identity rules. */
class JsonRecordStore(context: Context, preferencesName: String) {
    private val preferences = context.applicationContext.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    fun read(key: String): List<JSONObject> = synchronized(preferences) {
        runCatching {
            val rows = JSONArray(preferences.getString(key, "[]"))
            (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
        }.getOrDefault(emptyList())
    }

    fun write(key: String, rows: List<JSONObject>, limit: Int = DEFAULT_LIMIT) = synchronized(preferences) {
        require(limit >= 0) { "Record limit must not be negative" }
        val array = JSONArray()
        JsonRecordPolicy.limit(rows, limit).forEach(array::put)
        preferences.edit().putString(key, array.toString()).apply()
    }

    fun upsert(key: String, row: JSONObject, identity: (JSONObject) -> String, limit: Int = DEFAULT_LIMIT) = synchronized(preferences) {
        require(limit >= 0) { "Record limit must not be negative" }
        write(key, JsonRecordPolicy.upsert(read(key), row, identity, limit), limit)
    }

    fun remove(key: String, id: String, identity: (JSONObject) -> String) = synchronized(preferences) {
        write(key, JsonRecordPolicy.remove(read(key), id, identity))
    }

    fun clear(key: String) = synchronized(preferences) { write(key, emptyList()) }

    private companion object {
        const val DEFAULT_LIMIT = 200
    }
}

internal object JsonRecordPolicy {
    fun upsert(rows: List<JSONObject>, row: JSONObject, identity: (JSONObject) -> String, limit: Int): List<JSONObject> =
        limit(listOf(row) + rows.filterNot { identity(it) == identity(row) }, limit)

    fun remove(rows: List<JSONObject>, id: String, identity: (JSONObject) -> String): List<JSONObject> =
        rows.filterNot { identity(it) == id }

    fun limit(rows: List<JSONObject>, maximum: Int): List<JSONObject> = rows.take(maximum)
}
