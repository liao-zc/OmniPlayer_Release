package com.omniplayer.core

import android.content.Context
import com.omniplayer.core.config.FeatureConfigStore
import java.io.File
import java.security.MessageDigest

/** App-wide preferences and storage utilities shared by playback features. */
object SettingsStore {
    fun prefs(context: Context) = context.getSharedPreferences("player-settings", Context.MODE_PRIVATE)

    /** App-owned storage resolves to Android/data/<applicationId>/files on Android. */
    fun durableRoot(context: Context, download: Boolean): File = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        if (download) "Downloads" else "Cache"
    )

    fun maxDownloads(context: Context): Int {
        val configuredDefault = runCatching {
            FeatureConfigStore.readObject(context, "settings/catalog.json")
                .optJSONObject("globalDefaults")?.optInt("maxConcurrentDownloads", 5) ?: 5
        }.getOrDefault(5)
        return prefs(context).getInt("max-downloads", configuredDefault).coerceIn(1, 20)
    }

    fun validateRoot(path: String): File {
        require(path.startsWith("/")) { "请选择绝对路径" }
        val root = File(path).canonicalFile
        require(root.isDirectory || root.mkdirs()) { "无法创建目录 $root，请选择应用可写目录" }
        val probe = File.createTempFile("fmp-write-", ".tmp", root)
        try { probe.writeText("write-check") } finally { probe.delete() }
        return root
    }

    /** Move user media with a verified copy fallback when rename fails. */
    fun relocateDirectory(source: File, target: File): Boolean {
        val old = runCatching { source.canonicalFile }.getOrNull() ?: return false
        val new = runCatching { target.canonicalFile }.getOrNull() ?: return false
        if (old == new) return true
        if (!old.exists()) return new.mkdirs() || new.isDirectory
        if (!new.parentFile.exists() && !new.parentFile.mkdirs()) return false
        if (old.renameTo(new)) return true
        return runCatching {
            val sourceFiles = if (old.isDirectory) old.walkTopDown().filter { it.isFile }.toList() else listOf(old)
            if (old.isDirectory && !new.isDirectory && !new.mkdirs()) return false
            for (file in sourceFiles) {
                val relative = if (old.isDirectory) file.relativeTo(old) else File(file.name)
                val destination = File(new, relative.path)
                destination.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) return false }
                if (destination.isFile && sameContent(file, destination)) continue
                if (destination.exists()) return false
                file.copyTo(destination, overwrite = false)
                if (!sameContent(file, destination)) return false
            }
            sourceFiles.all { file ->
                val relative = if (old.isDirectory) file.relativeTo(old) else File(file.name)
                sameContent(file, File(new, relative.path))
            } && old.deleteRecursively()
        }.getOrDefault(false)
    }

    private fun sameContent(left: File, right: File): Boolean {
        if (!left.isFile || !right.isFile || left.length() != right.length()) return false
        fun digest(file: File): ByteArray {
            val hash = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    hash.update(buffer, 0, count)
                }
            }
            return hash.digest()
        }
        return digest(left).contentEquals(digest(right))
    }
}
