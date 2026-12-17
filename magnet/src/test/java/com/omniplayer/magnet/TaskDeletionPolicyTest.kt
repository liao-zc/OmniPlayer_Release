package com.omniplayer.magnet

import com.omniplayer.magnet.engine.TaskFilePathPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TaskDeletionPolicyTest {
    @Test fun resolvesOnlyFilesContainedByTaskRoot() {
        val root = Files.createTempDirectory("task-delete-root").toFile()
        try {
            val child = TaskFilePathPolicy.resolveChild(root, "Season 1/episode.mkv")
            assertEquals(java.io.File(root, "Season 1/episode.mkv").canonicalFile, child)
            assertEquals(null, TaskFilePathPolicy.resolveChild(root, "../outside.mkv"))
            assertEquals(null, TaskFilePathPolicy.resolveChild(root, java.io.File(root.parentFile!!, "outside.mkv").absolutePath))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun acceptsOnlyKnownOwnedTaskFolderLocations() {
        val base = Files.createTempDirectory("task-delete-owned").toFile()
        val valid = java.io.File(java.io.File(base, "OmniPlayerTasks"), "abc123")
        val legacy = java.io.File(java.io.File(base, "FreeMangnetPlayerTasks"), "abc123")
        val other = java.io.File(java.io.File(base, "Downloads"), "abc123")
        try {
            assertTrue(TaskFilePathPolicy.isOwnedTaskDirectory(valid, "abc123"))
            assertTrue(TaskFilePathPolicy.isOwnedTaskDirectory(legacy, "abc123"))
            assertFalse(TaskFilePathPolicy.isOwnedTaskDirectory(other, "abc123"))
            assertFalse(TaskFilePathPolicy.isOwnedTaskDirectory(valid, "different-id"))
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun removesOwnedTaskFolderOnlyAfterItsLastFileIsGone() {
        val base = Files.createTempDirectory("task-delete-empty").toFile()
        val folder = java.io.File(java.io.File(base, "OmniPlayerTasks"), "abc123")
        val sibling = java.io.File(folder, "other.mp4")
        try {
            assertTrue(sibling.parentFile!!.mkdirs())
            sibling.writeText("keep")

            assertFalse(TaskFilePathPolicy.deleteEmptyTaskDirectory(folder, "abc123"))
            assertTrue("a sibling file keeps the task directory", sibling.isFile)

            assertTrue(sibling.delete())
            assertTrue(TaskFilePathPolicy.deleteEmptyTaskDirectory(folder, "abc123"))
            assertFalse("the empty task directory is removed", folder.exists())
            assertTrue("the shared tasks parent remains", folder.parentFile!!.isDirectory)
        } finally {
            base.deleteRecursively()
        }
    }
}
