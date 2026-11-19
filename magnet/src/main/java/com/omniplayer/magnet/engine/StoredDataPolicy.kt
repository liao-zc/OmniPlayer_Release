package com.omniplayer.magnet.engine

import java.io.File

/** Minimal file facts needed to decide whether selected torrent data is complete on disk. */
data class StoredFileRequirement(
    val path: String,
    val size: Long,
    val downloaded: Long,
    val selected: Boolean,
    val currentPlayback: Boolean
)

/** Pure file-presence policy; filesystem access is supplied by the caller's local directories. */
object StoredDataPolicy {
    fun hasCompleteData(files: List<StoredFileRequirement>, folders: List<File>): Boolean {
        val wanted = files.filter { it.selected || it.currentPlayback }
        return wanted.isNotEmpty() && wanted.all { file ->
            file.size > 0L &&
                file.downloaded >= file.size &&
                folders.distinctBy(File::getAbsolutePath).any { folder ->
                    runCatching {
                        val root = folder.canonicalFile
                        val storedFile = File(root, file.path).canonicalFile
                        storedFile.path.startsWith(root.path + File.separator) &&
                            storedFile.isFile && storedFile.length() >= file.size
                    }.getOrDefault(false)
                }
        }
    }
}
