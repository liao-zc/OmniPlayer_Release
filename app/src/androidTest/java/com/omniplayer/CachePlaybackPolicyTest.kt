package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.magnet.CachePlaybackPolicy
import com.omniplayer.magnet.StoredVideos
import com.omniplayer.magnet.TaskFile
import com.omniplayer.magnet.TorrentTask
import com.omniplayer.magnet.LibraryEntry
import com.omniplayer.magnet.LibraryStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CachePlaybackPolicyTest {
    @Test fun completeVerifiedFileUsesDiskButPartialAndSparseFilesKeepTorrentReader() {
        assertTrue(CachePlaybackPolicy.useVerifiedLocalFile(100, 100, true, 100))
        assertTrue(CachePlaybackPolicy.useVerifiedLocalFile(100, 140, true, 100))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(100, 99, true, 100))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(100, 0, true, 100))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(100, 100, false, 100))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(100, 100, true, 99))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(0, 0, true, Long.MAX_VALUE))
    }

    @Test fun failedStreamRetriesOnceFromACompleteVerifiedLocalCopy() {
        assertTrue(CachePlaybackPolicy.retryFailedStreamFromLocalFile(false, true, false))
        assertFalse(CachePlaybackPolicy.retryFailedStreamFromLocalFile(true, true, false))
        assertFalse(CachePlaybackPolicy.retryFailedStreamFromLocalFile(false, false, false))
        assertFalse(CachePlaybackPolicy.retryFailedStreamFromLocalFile(false, true, true))
    }

    @Test fun completeFileInDownloadDestinationIsFoundButPartialFileIsNot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "verified-copy-test").apply { deleteRecursively(); mkdirs() }
        val cache = File(root, "cache").apply { mkdirs() }
        val downloads = File(root, "downloads").apply { mkdirs() }
        val file = TaskFile(0, "movie/movie.mp4", 8L, 8L)
        val task = TorrentTask("local-copy-test", "magnet:?xt=urn:btih:0000000000000000000000000000000000000001", "movie", cache, true)
        task.destination = downloads
        File(downloads, file.path).apply { parentFile?.mkdirs(); writeBytes(ByteArray(8)) }
        assertEquals(File(downloads, file.path).canonicalFile, StoredVideos.verifiedLocalFile(task, file)?.canonicalFile)
        assertEquals(null, StoredVideos.verifiedLocalFile(task, file.copy(done = 7L)))
        root.deleteRecursively()
    }

    @Test fun downloadListKeepsFirstSeenOrderWhenProgressIsUpdated() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("player-settings", 0)
        prefs.edit().remove("download-entries").commit()
        val first = "magnet:?xt=urn:btih:0000000000000000000000000000000000000001"
        val second = "magnet:?xt=urn:btih:0000000000000000000000000000000000000002"
        LibraryStore.updateDownload(context, "first", first, "queued")
        Thread.sleep(5)
        LibraryStore.updateDownload(context, "second", second, "queued")
        LibraryStore.updateDownload(context, "first", first, "downloading", 1, 2)
        assertEquals(listOf(first, second), LibraryStore.readDownloads(context).map { it.source })
        prefs.edit().remove("download-entries").commit()
    }
}
