package com.omniplayer.magnet

import android.content.Context
import android.os.Environment
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.core.SettingsStore
import java.io.File

/** Magnet-owned download and task paths. Keeps legacy migration beside the Magnet feature. */
object MagnetStoragePaths {
    private fun legacyRoot(context: Context, download: Boolean): File {
        val appFiles = context.getExternalFilesDir(null) ?: context.filesDir
        return File(File(appFiles, "Movies"), if (download) "Downloads" else "Cache")
    }

    private fun durableRoot(context: Context, download: Boolean): File =
        if (download) File(FeatureDownloadDirectories.path(context, "magnet"))
        else FeatureDownloadDirectories.cachePath(context, "magnet")

    fun root(context: Context, download: Boolean): File {
        val magnetPrefs = MagnetSettingsStore.prefs(context)
        val key = if (download) "download-path" else "cache-path"
        val legacy = legacyRoot(context, download)
        val configured = magnetPrefs.getString(key, null)?.let(::File)
        val durable = durableRoot(context, download)
        if (download && configured != null) {
            val hasLegacyAppFolder = generateSequence(configured.canonicalFile as File?) { it.parentFile }
                .any { isLegacyDownloadFolderName(it.name) }
            if (hasLegacyAppFolder && configured.canonicalFile != durable.canonicalFile &&
                SettingsStore.relocateDirectory(configured, durable)) {
                magnetPrefs.edit().putString("$key-legacy", configured.absolutePath).putString(key, durable.absolutePath).commit()
                FeatureDownloadDirectories.setPath(context, "magnet", durable.absolutePath)
                return durable
            }
        }
        if (configured != null && !isOldDefault(context, configured, download) &&
            runCatching { configured.canonicalFile != legacy.canonicalFile }.getOrDefault(true)) {
            if (download) FeatureDownloadDirectories.setPath(context, "magnet", configured.absolutePath)
            return configured
        }
        if (configured != null && isOldDefault(context, configured, download)) {
            val moved = if (download && configured.canonicalFile == File(context.getExternalFilesDir(null) ?: context.filesDir, "Downloads").canonicalFile) {
                relocateOldSharedDownloads(configured, durable)
            } else if (!download) relocateMagnetCache(configured, durable)
            else SettingsStore.relocateDirectory(configured, durable)
            if (moved) {
                magnetPrefs.edit().putString("$key-legacy", configured.absolutePath).putString(key, durable.absolutePath).commit()
                FeatureDownloadDirectories.setPath(context, "magnet", durable.absolutePath)
                return durable
            }
            if (download) FeatureDownloadDirectories.setPath(context, "magnet", configured.absolutePath)
            return configured
        }
        if (configured == null) {
            val oldGlobalPath = SettingsStore.prefs(context).getString(key, null)?.let(::File)
            if (oldGlobalPath != null && !isOldDefault(context, oldGlobalPath, download)) {
                FeatureDownloadDirectories.setPath(context, "magnet", oldGlobalPath.absolutePath)
                magnetPrefs.edit().putString(key, oldGlobalPath.absolutePath).apply()
                return oldGlobalPath
            }
            if (download) {
                FeatureDownloadDirectories.setPath(context, "magnet", durable.absolutePath)
                magnetPrefs.edit().putString(key, durable.absolutePath).apply()
                return durable
            }
        }

        val source = configured ?: legacy
        if (SettingsStore.relocateDirectory(source, durable)) {
            magnetPrefs.edit().putString("$key-legacy", source.absolutePath).putString(key, durable.absolutePath).commit()
            return durable
        }
        return source
    }

    private fun isOldDefault(context: Context, path: File, download: Boolean): Boolean {
        val oldPaths = if (!download) listOf(
            File(context.getExternalFilesDir(null) ?: context.filesDir, "Cache"),
            legacyRoot(context, false)
        ) else listOf(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "magnet"),
            File(context.getExternalFilesDir(null) ?: context.filesDir, "Downloads"),
            legacyRoot(context, true)
        )
        return oldPaths.any { old -> runCatching { path.canonicalFile == old.canonicalFile }.getOrDefault(false) }
    }

    private fun relocateOldSharedDownloads(source: File, target: File): Boolean = runCatching {
        val excluded = setOf("magnet", "movie", "network", "live")
        if (!target.isDirectory && !target.mkdirs()) return false
        source.listFiles().orEmpty().filterNot { it.name.lowercase() in excluded }
            .all { child -> SettingsStore.relocateDirectory(child, File(target, child.name)) }
    }.getOrDefault(false)

    private fun relocateMagnetCache(source: File, target: File): Boolean = runCatching {
        if (!target.isDirectory && !target.mkdirs()) return false
        val owned = setOf("OmniPlayerTasks", "FreeMagnetPlayerTasks", "FreeMangnetPlayerTasks", "FreeMangetPlayerTasks")
        source.listFiles().orEmpty().filter { it.name in owned }
            .all { child -> SettingsStore.relocateDirectory(child, File(target, child.name)) }
    }.getOrDefault(false)

    fun taskFolder(context: Context, download: Boolean, id: String): File {
        val base = root(context, download)
        val current = File(base, "OmniPlayerTasks/$id")
        val legacyFolders = listOf("FreeMagnetPlayerTasks", "FreeMangnetPlayerTasks", "FreeMangetPlayerTasks")
            .map { File(base, "$it/$id") }
        if (!current.exists()) {
            legacyFolders.firstOrNull(File::exists)?.let { legacy ->
                current.parentFile?.let { if (!it.exists()) it.mkdirs() }
                if (!legacy.renameTo(current)) return legacy
            }
        }
        return current.apply { require(isDirectory || mkdirs()) { "无法创建磁力任务目录" } }
    }

    fun existingTaskFolder(context: Context, download: Boolean, id: String): File? {
        val key = if (download) "download-path" else "cache-path"
        val roots = listOfNotNull(
            MagnetSettingsStore.prefs(context).getString(key, null)?.let(::File),
            legacyRoot(context, download),
            durableRoot(context, download)
        )
        return roots.flatMap { root ->
            listOf(File(root, "OmniPlayerTasks/$id")) +
                listOf("FreeMagnetPlayerTasks", "FreeMangnetPlayerTasks", "FreeMangetPlayerTasks")
                    .map { File(root, "$it/$id") }
        }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
            .firstOrNull { it.isDirectory }
    }

    fun durableTaskPath(context: Context, rawPath: String): File {
        val original = File(rawPath)
        for (download in listOf(true, false)) {
            val key = if (download) "download-path" else "cache-path"
            val prefs = MagnetSettingsStore.prefs(context)
            val roots = listOfNotNull(
                prefs.getString(key, null)?.let(::File),
                prefs.getString("$key-legacy", null)?.let(::File),
                legacyRoot(context, download)
            ).mapNotNull { runCatching { it.canonicalFile }.getOrNull() }.distinct()
            val newRoot = root(context, download).canonicalFile
            val source = original.canonicalFile
            for (oldRoot in roots) if (source == oldRoot || source.path.startsWith(oldRoot.path + File.separator)) {
                val relative = source.path.removePrefix(oldRoot.path).trimStart(File.separatorChar)
                return if (relative.isEmpty()) newRoot else File(newRoot, relative)
            }
        }
        return original
    }

    fun isLegacyDownloadFolderName(name: String): Boolean = name.lowercase() in
        setOf("freemagnetplayer", "freemangnetplayer", "freemangetplayer")
}
