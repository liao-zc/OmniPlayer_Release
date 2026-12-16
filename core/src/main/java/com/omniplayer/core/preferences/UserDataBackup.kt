package com.omniplayer.core

import android.content.Context
import android.os.Environment
import android.system.Os
import java.io.File

/** Keeps a recovery snapshot with this app's Android/data/<applicationId>/files directory. */
object UserDataBackup {
    private const val BACKUP_FOLDER = "Recovery/shared_prefs"

    private fun storageBase(context: Context): File? = runCatching {
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) null
        else Environment.getExternalStorageDirectory()
    }.getOrNull()
    private fun isAvailable(context: Context): Boolean = storageBase(context)?.let {
        runCatching { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }.getOrDefault(false)
    } ?: false

    private fun backupDirectory(context: Context): File = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        BACKUP_FOLDER
    )

    /** Snapshot all SharedPreferences after an Activity leaves the foreground. */
    fun snapshot(context: Context): Int {
        if (!isAvailable(context)) return 0
        val source = File(context.applicationInfo.dataDir, "shared_prefs")
        val target = backupDirectory(context)
        if (!source.isDirectory && !source.mkdirs()) return 0
        if (!target.isDirectory && !target.mkdirs()) return 0
        val preferences = source.listFiles().orEmpty()
            .filter { it.isFile && it.extension == "xml" }
            .count { copyAtomically(it, File(target, it.name), overwrite = true) }
        return preferences + copyUserFiles(context, toBackup = true)
    }

    /** Restore only missing preference files; current installation state always wins. */
    fun restorePreferencesIfNeeded(context: Context): Int {
        if (!isAvailable(context)) return 0
        val source = backupDirectory(context).takeIf { it.isDirectory } ?: return 0
        val target = File(context.applicationInfo.dataDir, "shared_prefs")
        if (!source.isDirectory) return 0
        if (!target.isDirectory && !target.mkdirs()) return 0
        return source.listFiles().orEmpty()
            .filter { it.isFile && it.extension == "xml" }
            .count { copyAtomically(it, File(target, it.name), overwrite = false) }
    }

    /** Restore missing preferences and imported files; current installation state always wins. */
    fun restoreIfNeeded(context: Context): Int =
        restorePreferencesIfNeeded(context) + copyUserFiles(context, toBackup = false)

    private fun copyUserFiles(context: Context, toBackup: Boolean): Int {
        val sharedPrefsBackup = backupDirectory(context)
        val sourceRoot = if (toBackup) context.filesDir else File(
            sharedPrefsBackup.parentFile,
            "files"
        )
        val targetRoot = if (toBackup) File(sharedPrefsBackup.parentFile, "files") else context.filesDir
        val selected = listOf(File(sourceRoot, "custom-font.ttf"), File(sourceRoot, "iptv-sources"))
        return selected.sumOf { item ->
            if (!item.exists()) return@sumOf 0
            val files = if (item.isFile) listOf(item) else item.walkTopDown().filter { it.isFile }.toList()
            files.count { file ->
                val relative = file.relativeTo(sourceRoot)
                copyAtomically(file, File(targetRoot, relative.path), overwrite = toBackup)
            }
        }
    }

    fun copyAtomically(source: File, target: File, overwrite: Boolean): Boolean = runCatching {
        if (!source.isFile || (!overwrite && target.exists())) return false
        target.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) return false }
        val temporary = File(target.parentFile, target.name + ".tmp")
        source.inputStream().use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
        if (!overwrite && target.exists()) {
            temporary.delete()
            return false
        }
        val renamed = runCatching { Os.rename(temporary.absolutePath, target.absolutePath) }.isSuccess
        if (!renamed) {
            temporary.delete()
            return false
        }
        true
    }.getOrDefault(false)
}
