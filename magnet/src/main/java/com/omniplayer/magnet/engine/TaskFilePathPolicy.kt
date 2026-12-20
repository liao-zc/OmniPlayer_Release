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

    /** Deletes only an empty task-owned directory; siblings keep the shared task folder alive. */
    fun deleteEmptyTaskDirectory(folder: File, taskId: String): Boolean = runCatching {
        val canonical = folder.canonicalFile
        canonical.isDirectory && isOwnedTaskDirectory(canonical, taskId) &&
            canonical.list()?.isEmpty() == true && canonical.delete()
    }.getOrDefault(false)

    /** Removes the shared task parent only when the deleted task was its last child. */
    fun deleteEmptyTaskParent(folder: File, taskId: String): Boolean = runCatching {
        val canonical = folder.canonicalFile
        val parent = canonical.parentFile ?: return false
        canonical.name == taskId && parent.name in setOf("OmniPlayerTasks", "FreeMangnetPlayerTasks") &&
            parent.isDirectory && parent.list()?.isEmpty() == true && parent.delete()
    }.getOrDefault(false)

    /** Deletes one task folder and then removes its shared parent only if no sibling remains. */
    fun deleteTaskDirectory(folder: File, taskId: String): Boolean = runCatching {
        val canonical = folder.canonicalFile
        if (!isOwnedTaskDirectory(canonical, taskId)) return false
        if (canonical.exists() && !canonical.deleteRecursively()) return false
        val parent = canonical.parentFile ?: return false
        if (parent.name !in setOf("OmniPlayerTasks", "FreeMangnetPlayerTasks")) return false
        if (parent.isDirectory && parent.list()?.isEmpty() == true && !deleteEmptyTaskParent(canonical, taskId)) return false
        !canonical.exists()
    }.getOrDefault(false)
}
