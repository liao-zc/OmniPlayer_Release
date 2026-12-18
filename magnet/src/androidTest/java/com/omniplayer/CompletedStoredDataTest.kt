package com.omniplayer

import com.omniplayer.magnet.model.*

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import com.omniplayer.magnet.TorrentTasks
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CompletedStoredDataTest {
    @Test fun completedToggleRequiresAFullFileOnDisk() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val root = File(context.cacheDir, "completed-toggle-${System.nanoTime()}").apply { mkdirs() }
        val task = TorrentTask("completed-toggle", "magnet:?xt=urn:btih:0123456789012345678901234567890123456789", "Completed", root, false).apply {
            files = listOf(TaskFile(0, "movie.mp4", 4, 4))
            selected = setOf(0)
        }
        try {
            File(root, "movie.mp4").writeBytes(byteArrayOf(1, 2, 3, 4))
            assertTrue(TorrentTasks.hasCompleteStoredData(task))

            File(root, "movie.mp4").writeBytes(byteArrayOf(1, 2, 3))
            assertFalse(TorrentTasks.hasCompleteStoredData(task))

            File(root, "movie.mp4").delete()
            assertFalse(TorrentTasks.hasCompleteStoredData(task))
        } finally {
            root.deleteRecursively()
        }
    }
}
