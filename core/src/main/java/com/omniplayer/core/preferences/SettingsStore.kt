package com.omniplayer.core
import android.content.Context
import com.omniplayer.core.config.FeatureConfigStore
import android.os.Build
import android.os.Environment
import java.io.File
import java.security.MessageDigest

object SettingsStore {
    private val failedRootMoves = mutableSetOf<String>()

    /** Retry root moves after storage permission changes; a previous denial is transient. */
    fun resetFailedRootMoves() = synchronized(failedRootMoves) { failedRootMoves.clear() }

    private fun relocateRootOnce(source: File, target: File): Boolean {
        val access = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        val key = "${runCatching { source.canonicalPath }.getOrDefault(source.absolutePath)} -> ${runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)} | shared-access=$access"
        synchronized(failedRootMoves) {
            if (key in failedRootMoves) return false
            val moved = runCatching { relocateDirectory(source, target) }.getOrDefault(false)
            if (!moved) failedRootMoves.add(key)
            return moved
        }
    }

    /** Move former shared download contents into magnet while preserving sibling feature folders. */
    private fun relocateDownloadChildrenOnce(source: File, target: File): Boolean {
        val excluded = setOf("magnet", "movie", "network", "live")
        return runCatching {
            if (!target.isDirectory && !target.mkdirs()) return false
            source.listFiles().orEmpty()
                .filterNot { it.name.lowercase() in excluded }
                .all { child -> relocateDirectory(child, File(target, child.name)) }
        }.getOrDefault(false)
    }

    fun isLegacyDownloadFolderName(name: String): Boolean = name.lowercase() in setOf(
        "freemagnetplayer", "freemangnetplayer", "freemangetplayer"
    )
    fun prefs(c: Context) = c.getSharedPreferences("player-settings", Context.MODE_PRIVATE)
    private fun legacyRoot(c: Context, download: Boolean): File {
        val appFiles = c.getExternalFilesDir(null) ?: c.filesDir
        return File(File(appFiles, "Movies"), if (download) "Downloads" else "Cache")
    }
    /** App-owned storage resolves to Android/data/<applicationId>/files on Android. */
    fun durableRoot(c: Context, download: Boolean): File = File(
        c.getExternalFilesDir(null) ?: c.filesDir,
        if (download) "Downloads" else "Cache"
    )

    fun root(c: Context, download: Boolean): File {
        FeatureDownloadDirectories.removeEmptyLegacyMoviesDirectory(c)
        val key = if (download) "download-path" else "cache-path"
        val legacy = legacyRoot(c, download)
        val configured = prefs(c).getString(key, null)?.let(::File)
        if (download && configured != null) {
            val featureDefault = File(FeatureDownloadDirectories.path(c, "magnet"))
            if (runCatching { configured.canonicalFile == featureDefault.canonicalFile }.getOrDefault(false)) {
                return featureDefault
            }
            val publicDownloadDefault = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "magnet"
            )
            val oldSharedDefault = durableRoot(c, true)
            val isOldFeatureDefault = listOf(publicDownloadDefault, oldSharedDefault).any { previous ->
                runCatching { configured.canonicalFile == previous.canonicalFile }.getOrDefault(false)
            }
            if (isOldFeatureDefault) {
                val migrated = if (configured.canonicalFile == oldSharedDefault.canonicalFile) {
                    relocateDownloadChildrenOnce(configured, featureDefault)
                } else {
                    relocateRootOnce(configured, featureDefault)
                }
                if (migrated) {
                    prefs(c).edit().putString("$key-legacy", configured.absolutePath)
                        .putString(key, featureDefault.absolutePath).commit()
                    return featureDefault
                }
                return configured
            }
            // Recognize previous spellings so existing user data is migrated.
            val hasLegacyAppName = generateSequence(configured.canonicalFile as File?) { it.parentFile }
                .any { isLegacyDownloadFolderName(it.name) }
            if (hasLegacyAppName) {
                val target = featureDefault
                if (configured.canonicalFile != target.canonicalFile && relocateRootOnce(configured, target)) {
                    prefs(c).edit().putString("$key-legacy", configured.absolutePath).putString(key, target.absolutePath).commit()
                    return target
                }
            }
        }
        val appOwnedRoots = (listOfNotNull(c.getExternalFilesDir(null)) + c.externalMediaDirs.filterNotNull())
            .mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
        if (configured != null && runCatching { configured.canonicalFile != legacy.canonicalFile }.getOrDefault(true)) {
            val selected = runCatching { configured.canonicalFile }.getOrNull()
            val isAppScoped = selected != null && appOwnedRoots.any {
                selected == it || selected.path.startsWith(it.path + File.separator)
            }
            if (!isAppScoped) return configured
            return configured
        }

        // New installs keep their data in Android/data/<applicationId>/files;
        // Android preserves this app-owned directory across in-place upgrades.
        val durable = if (download) File(FeatureDownloadDirectories.path(c, "magnet")) else FeatureDownloadDirectories.cachePath(c, "magnet")
        if (download && configured == null) {
            return File(FeatureDownloadDirectories.path(c, "magnet"))
        }
        if (relocateRootOnce(legacy, durable)) {
            prefs(c).edit().putString("$key-legacy", legacy.absolutePath).putString(key, durable.absolutePath).commit()
            FeatureDownloadDirectories.removeEmptyLegacyMoviesDirectory(c)
            return durable
        }
        return durable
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

    /** Move user media when possible, with a verified copy fallback for scoped-storage rename failures. */
    fun relocateDirectory(source: File, target: File): Boolean {
        val old = runCatching { source.canonicalFile }.getOrNull() ?: return false
        val new = runCatching { target.canonicalFile }.getOrNull() ?: return false
        if (old == new) return true
        if (!old.exists()) return new.mkdirs() || new.isDirectory
        if (!new.parentFile.exists() && !new.parentFile.mkdirs()) return false
        if (old.renameTo(new)) return true

        // Some Android storage providers reject File.renameTo across app-owned
        // external storage roots. Copy every file and verify it before deleting
        // the source; an interrupted move can safely be retried on next launch.
        return runCatching {
            val sourceFiles = if (old.isDirectory) old.walkTopDown().filter { it.isFile }.toList() else listOf(old)
            if (old.isDirectory && !new.isDirectory && !new.mkdirs()) return false
            for (file in sourceFiles) {
                val relative = if (old.isDirectory) file.relativeTo(old) else File(file.name)
                val destination = File(new, relative.path)
                destination.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) return false }
                if (destination.isFile && sameContent(file, destination)) continue
                // Never overwrite different destination data. Leave the legacy
                // source intact so the user can still access both copies.
                if (destination.exists()) return false
                file.copyTo(destination, overwrite = false)
                if (!sameContent(file, destination)) return false
            }
            val verified = sourceFiles.all { file ->
                val relative = if (old.isDirectory) file.relativeTo(old) else File(file.name)
                sameContent(file, File(new, relative.path))
            }
            verified && old.deleteRecursively()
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

    fun maxDownloads(c: Context): Int {
        val configuredDefault = runCatching {
            FeatureConfigStore.readObject(c, "settings/catalog.json")
                .optJSONObject("globalDefaults")?.optInt("maxConcurrentDownloads", 5) ?: 5
        }.getOrDefault(5)
        return prefs(c).getInt("max-downloads", configuredDefault).coerceIn(1, 20)
    }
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
    /** Locate an existing legacy task directory without creating obsolete empty folders. */
    fun existingTaskFolder(c: Context, download: Boolean, id: String): File? {
        val key = if (download) "download-path" else "cache-path"
        val roots = listOfNotNull(
            prefs(c).getString(key, null)?.let(::File),
            legacyRoot(c, download),
            durableRoot(c, download)
        )
        return roots.flatMap { root ->
            listOf(File(root, "OmniPlayerTasks/$id"), File(root, "FreeMangnetPlayerTasks/$id"))
        }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
            .firstOrNull { it.isDirectory }
    }
}
