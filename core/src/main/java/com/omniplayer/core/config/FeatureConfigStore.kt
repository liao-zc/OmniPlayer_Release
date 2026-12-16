package com.omniplayer.core.config

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Converts feature-owned JSON rows to and from feature models. */
interface FeatureConfigAdapter<T> {
    fun decode(row: JSONObject): T?
    fun encode(value: T): JSONObject
}

/** Shared reader and preference codec for feature-owned configuration. */
object FeatureConfigStore {
    fun readObject(context: Context, assetPath: String): JSONObject =
        context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { input ->
            JSONObject(input.readText().trimStart('\uFEFF'))
        }

    fun readRows(context: Context, assetPath: String, collection: String): JSONArray =
        readObject(context, assetPath).optJSONArray(collection) ?: JSONArray()

    fun <T> loadBundled(
        context: Context,
        assetPath: String,
        collection: String,
        adapter: FeatureConfigAdapter<T>
    ): List<T> = decodeRows(readRows(context, assetPath, collection), adapter)

    fun <T> loadSaved(
        context: Context,
        preferencesName: String,
        key: String,
        adapter: FeatureConfigAdapter<T>
    ): List<T>? {
        val raw = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE).getString(key, null)
            ?: return null
        return runCatching { decodeRows(JSONArray(raw), adapter) }.getOrNull()
    }

    fun <T> save(
        context: Context,
        preferencesName: String,
        key: String,
        values: List<T>,
        adapter: FeatureConfigAdapter<T>
    ) {
        val rows = JSONArray()
        values.forEach { rows.put(adapter.encode(it)) }
        context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
            .edit().putString(key, rows.toString()).apply()
    }

    fun <T> decodeRows(rows: JSONArray, adapter: FeatureConfigAdapter<T>): List<T> = buildList {
        for (index in 0 until rows.length()) {
            rows.optJSONObject(index)?.let(adapter::decode)?.let(::add)
        }
    }
}
