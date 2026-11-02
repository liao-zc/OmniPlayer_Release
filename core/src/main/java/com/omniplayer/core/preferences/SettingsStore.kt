package com.omniplayer.core
import android.content.Context
import android.os.Environment
import java.io.File

object SettingsStore {
    fun prefs(c: Context) = c.getSharedPreferences("player-settings", Context.MODE_PRIVATE)
    private fun legacyRoot(c: Context, download: Boolean): File = File(
        c.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: c.filesDir,
        if (download) "Downloads" else "Cache"
    )
    private fun durableMediaBase(c: Context): File? = c.externalMediaDirs.firstOrNull()?.takeIf {
        runCatching { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }.getOrDefault(false)
    }

    /** User media lives outside Android/data so it survives uninstall/reinstall. */
    fun durableRoot(c: Context, download: Boolean): File = File(
        File(durableMediaBase(c) ?: c.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: c.filesDir, "OmniPlayer"),
        if (download) "Downloads" else "Cache"
    )

    fun root(c: Context, download: Boolean): File {
        val key = if (download) "download-path" else "cache-path"
        val legacy = legacyRoot(c, download)
        val configured = prefs(c).getString(key, null)?.let(::File)
        val appExternal = c.getExternalFilesDir(null)?.let { runCatching { it.canonicalFile }.getOrNull() }
        if (configured != null && runCatching { configured.canonicalFile != legacy.canonicalFile }.getOrDefault(true)) {
            val selected = runCatching { configured.canonicalFile }.getOrNull()
            val isAppScoped = selected != null && appExternal != null &&
                (selected == appExternal || selected.path.startsWith(appExternal.path + File.separator))
            if (!isAppScoped || durableMediaBase(c) == null) return configured
            val durable = durableRoot(c, download)
            if (relocateDirectory(configured, durable)) {
                prefs(c).edit().putString("$key-legacy", configured.absolutePath).putString(key, durable.absolutePath).commit()
                return durable
            }
            return configured
        }

        // Android/media is owned by this app but survives removal of its APK.
        // Fall back to the old writable path only on devices without mounted shared media.
        if (durableMediaBase(c) == null) return configured ?: legacy
        val durable = durableRoot(c, download)
        if (relocateDirectory(legacy, durable)) {
            prefs(c).edit().putString("$key-legacy", legacy.absolutePath).putString(key, durable.absolutePath).commit()
            return durable
        }
        return configured ?: legacy
    }

    /** Rebase a persisted task path after its legacy app-specific directory was moved. */
    fun durableTaskPath(c: Context, rawPath: String): File {
        val original = File(rawPath)
        for (download in listOf(true, false)) {
            val key = if (download) "download-path" else "cache-path"
            val savedRoot = prefs(c).getString(key, null)?.let(::File)
            val migratedRoot = prefs(c).getString("$key-legacy", null)?.let(::File)
            val oldRoots = listOfNotNull(savedRoot, migratedRoot, legacyRoot(c, download)).mapNotNull { runCatching { it.canonicalFile }.getOrNull() }.distinct()
            val new = root(c, download).canonicalFile
            val source = original.canonicalFile
            for (old in oldRoots) {
                if (source == old || source.path.startsWith(old.path + File.separator)) {
                    val relative = source.path.removePrefix(old.path).trimStart(File.separatorChar)
                    return if (relative.isEmpty()) new else File(new, relative)
                }
            }
        }
        return original
    }

    /** Atomic same-volume move; on failure leave the source untouched and keep using it. */
    fun relocateDirectory(source: File, target: File): Boolean {
        val old = runCatching { source.canonicalFile }.getOrNull() ?: return false
        val new = runCatching { target.canonicalFile }.getOrNull() ?: return false
        if (old == new) return true
        if (new.exists()) return !old.exists()
        if (!old.exists()) return new.mkdirs() || new.isDirectory
        if (!new.parentFile.exists() && !new.parentFile.mkdirs()) return false
        return old.renameTo(new)
    }

    fun maxDownloads(c: Context) = prefs(c).getInt("max-downloads", 5).coerceIn(1, 8)
    fun maxCaches(c: Context) = prefs(c).getInt("max-caches", 10).coerceIn(1, 100)
    fun validateRoot(path: String): File {
        require(path.startsWith("/")) { "请输入绝对路径" }
        val root = File(path).canonicalFile
        require(root.isDirectory || root.mkdirs()) { "无法创建目录：$root，请选择应用可写目录" }
        val probe = File.createTempFile("fmp-write-", ".tmp", root)
        try { probe.writeText("write-check") } finally { probe.delete() }
        return root
    }
    fun taskFolder(c: Context, download: Boolean, id: String): File {
        val base = root(c, download)
        val current = File(base, "OmniPlayerTasks/$id")
        val legacy = File(base, "FreeMangnetPlayerTasks/$id")
        if (!current.exists() && legacy.exists()) {
            current.parentFile?.let { if (!it.exists()) it.mkdirs() }
            if (!legacy.renameTo(current)) return legacy
        }
        return current.apply { require(isDirectory || mkdirs()) { "无法创建任务目录" } }
    }
}
