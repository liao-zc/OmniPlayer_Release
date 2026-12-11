package com.omniplayer.magnet.engine

import java.io.File

/** Path checks shared by task deletion code and JVM tests. */
object TaskFilePathPolicy {
    fun resolveChild(root: File, relativePath: String): File? = runCatching {
        if (File(relativePath).isAbsolute) return null
        val canonicalRoot = root.canonicalFile
        val child = File(canonicalRoot, relativePath).canonicalFile
        child.takeIf { it.path.startsWith(canonicalRoot.path + File.separator) }
    }.getOrNull()

    fun isOwnedTaskDirectory(folder: File, taskId: String): Boolean = runCatching {
        val canonical = folder.canonicalFile
        canonical.name == taskId &&
            canonical.parentFile?.name in setOf("OmniPlayerTasks", "FreeMangnetPlayerTasks")
    }.getOrDefault(false)
}
