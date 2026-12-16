package com.omniplayer.magnet

import com.omniplayer.magnet.engine.StoredDataPolicy
import com.omniplayer.magnet.engine.StoredFileRequirement
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class CompletedStoredDataTest {
    @Test fun selectedFileMustExistAtItsDeclaredCompleteSize() {
        val root = Files.createTempDirectory("stored-data-policy").toFile()
        val file = java.io.File(root, "movie.mp4")
        val requirement = StoredFileRequirement(
            path = "movie.mp4", size = 4, downloaded = 4, selected = true, currentPlayback = false
        )
        try {
            file.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertTrue(StoredDataPolicy.hasCompleteData(listOf(requirement), listOf(root)))

            file.writeBytes(byteArrayOf(1, 2, 3))
            assertFalse(StoredDataPolicy.hasCompleteData(listOf(requirement), listOf(root)))

            file.delete()
            assertFalse(StoredDataPolicy.hasCompleteData(listOf(requirement), listOf(root)))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun currentStreamingFileCountsEvenWhenItIsNotSelectedForDownload() {
        val root = Files.createTempDirectory("stored-stream-policy").toFile()
        val current = StoredFileRequirement(
            path = "playing.mkv", size = 4, downloaded = 4, selected = false, currentPlayback = true
        )
        val unselected = current.copy(currentPlayback = false)
        try {
            java.io.File(root, "playing.mkv").writeBytes(byteArrayOf(1, 2, 3, 4))
            assertTrue(StoredDataPolicy.hasCompleteData(listOf(current), listOf(root)))
            assertFalse(StoredDataPolicy.hasCompleteData(listOf(unselected), listOf(root)))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun fileOutsideTaskFolderNeverCountsAsCompleteData() {
        val root = Files.createTempDirectory("stored-path-boundary").toFile()
        val outside = java.io.File(root.parentFile, "${root.name}-outside.bin")
        val requirement = StoredFileRequirement(
            path = "../${outside.name}", size = 4, downloaded = 4, selected = true, currentPlayback = false
        )
        try {
            outside.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertFalse(StoredDataPolicy.hasCompleteData(listOf(requirement), listOf(root)))
        } finally {
            root.deleteRecursively()
            outside.delete()
        }
    }
}
