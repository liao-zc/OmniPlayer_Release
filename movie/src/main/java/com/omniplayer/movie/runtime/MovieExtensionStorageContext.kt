package com.omniplayer.movie.runtime

import android.content.Context
import android.content.ContextWrapper
import com.omniplayer.core.FeatureDownloadDirectories
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/** Keeps ordinary TVBox extension file APIs inside the movie feature cache. */
object MovieExtensionStorageContext {
    @JvmStatic
    fun create(host: Context, providerKey: String): Context = ScopedContext(
        host.applicationContext,
        File(FeatureDownloadDirectories.cachePath(host, "movie"), "extensions/${providerDirectory(providerKey)}")
    )

    private fun providerDirectory(key: String): String {
        val readable = key.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9._-]+"), "-")
            .trim('-', '.', '_')
            .take(40)
            .ifBlank { "provider" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .take(6)
            .joinToString("") { "%02x".format(it) }
        return "$readable-$digest"
    }

    private class ScopedContext(base: Context, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getDataDir(): File = directory("data")
        override fun getFilesDir(): File = directory("files")
        override fun getCacheDir(): File = directory("cache")
        override fun getCodeCacheDir(): File = directory("code-cache")
        override fun getNoBackupFilesDir(): File = directory("no-backup")
        override fun getExternalFilesDir(type: String?): File = typedDirectory("external-files", type)
        override fun getExternalCacheDir(): File = directory("external-cache")
        override fun getObbDir(): File = directory("obb")
        override fun getExternalMediaDirs(): Array<File> = arrayOf(directory("external-media"))
        override fun getExternalFilesDirs(type: String?): Array<File> = arrayOf(typedDirectory("external-files", type))
        override fun getExternalCacheDirs(): Array<File> = arrayOf(directory("external-cache"))
        override fun getDir(name: String, mode: Int): File = child("app-data", name)
        override fun getDatabasePath(name: String): File = child("databases", name.substringAfterLast('/'))

        private fun typedDirectory(parent: String, type: String?): File {
            var target = directory(parent)
            type.orEmpty().split('/', '\\').filter { it.isNotBlank() && it != "." && it != ".." }
                .forEach { target = child(target.relativeTo(root).path, it) }
            return target
        }

        private fun directory(relative: String): File = child(relative, "")

        private fun child(parent: String, name: String): File {
            val parentDirectory = File(root, parent)
            val segments = name.split('/', '\\').filter { it.isNotBlank() && it != "." && it != ".." }
            val target = segments.fold(parentDirectory) { current, segment -> File(current, segment) }
            if (!target.isDirectory && !target.mkdirs() && !target.isDirectory) {
                throw IllegalStateException("Cannot create movie extension storage directory: $target")
            }
            return target
        }
    }
}
