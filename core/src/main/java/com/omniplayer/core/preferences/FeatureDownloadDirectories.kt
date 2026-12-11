package com.omniplayer.core

import android.content.Context
import android.os.Environment
import java.io.File

/** Shared per-feature download roots used by independent feature modules. */
object FeatureDownloadDirectories {
    private const val PREFERENCES = "feature-download-directories"
    private val features = setOf("magnet", "movie", "network")

    fun path(context: Context, feature: String): String {
        require(feature in features) { "Unknown download feature: $feature" }
        val default = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), feature)
        val saved = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(feature, null)?.takeIf(String::isNotBlank)?.let(::File)
        val root = saved ?: default
        if (!root.isDirectory) root.mkdirs()
        return root.absolutePath
    }

    fun setPath(context: Context, feature: String, path: String) {
        require(feature in features) { "Unknown download feature: $feature" }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(feature, path).apply()
    }
}
