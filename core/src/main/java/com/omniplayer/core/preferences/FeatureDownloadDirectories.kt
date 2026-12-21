package com.omniplayer.core

import android.content.Context
import android.os.Environment
import java.io.File

/** Shared per-feature download roots used by independent feature modules. */
object FeatureDownloadDirectories {
    private const val PREFERENCES = "feature-download-directories"
    val featureIds = setOf("magnet", "movie", "network", "live")

    fun ensureDefaults(context: Context, feature: String) {
        require(feature in featureIds) { "Unknown download feature: $feature" }
        path(context, feature)
        File(cachePath(context, feature), "images").let { if (!it.isDirectory) it.mkdirs() }
        removeEmptyLegacyMoviesDirectory(context)
        removeEmptyLegacyMediaDirectory(context)
    }

    internal fun removeEmptyLegacyMoviesDirectory(context: Context) {
        val appFiles = context.getExternalFilesDir(null) ?: context.filesDir
        val legacy = File(appFiles, "Movies")
        if (legacy.isDirectory && legacy.list()?.isEmpty() == true) legacy.delete()
    }

    private fun removeEmptyLegacyMediaDirectory(context: Context) {
        val legacy = File(
            File(Environment.getExternalStorageDirectory(), "Android/media"),
            context.packageName
        )
        if (legacy.isDirectory && legacy.list()?.isEmpty() == true) legacy.delete()
    }

    fun path(context: Context, feature: String): String {
        require(feature in featureIds) { "Unknown download feature: $feature" }
        val default = defaultDirectory(context, feature)
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val saved = preferences.getString(feature, null)?.takeIf(String::isNotBlank)
        val legacyDefault = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            feature
        )
        val rootPath = migrateLegacyDefault(context, feature, saved ?: legacyDefault.absolutePath)
        if (saved != null && rootPath != saved) preferences.edit().putString(feature, rootPath).apply()
        if (!rootPath.startsWith("content://")) File(rootPath).let { if (!it.isDirectory) it.mkdirs() }
        return rootPath
    }

    fun cachePath(context: Context, feature: String): File {
        val directory = cacheDirectory(context, feature)
        return directory.apply { if (!isDirectory) mkdirs() }
    }

    fun cacheDirectory(context: Context, feature: String): File {
        require(feature in featureIds) { "Unknown cache feature: $feature" }
        val appFiles = context.getExternalFilesDir(null) ?: context.filesDir
        return File(File(appFiles, "Cache"), feature)
    }

    fun migrateLegacyDefault(context: Context, feature: String, path: String): String {
        require(feature in featureIds) { "Unknown download feature: $feature" }
        if (path.startsWith("content://")) return path
        val oldDefault = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), feature)
        val newDefault = defaultDirectory(context, feature)
        val matchesOldDefault = runCatching { File(path).canonicalFile == oldDefault.canonicalFile }.getOrDefault(false)
        if (!matchesOldDefault) return path
        return if (SettingsStore.relocateDirectory(oldDefault, newDefault)) newDefault.absolutePath else path
    }

    private fun defaultDirectory(context: Context, feature: String): File {
        val appFiles = context.getExternalFilesDir(null) ?: context.filesDir
        return File(File(appFiles, "Downloads"), feature)
    }

    fun setPath(context: Context, feature: String, path: String) {
        require(feature in featureIds) { "Unknown download feature: $feature" }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(feature, path).apply()
    }
}
