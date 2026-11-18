package com.omniplayer

import com.omniplayer.magnet.model.*

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.magnet.CachePlaybackPolicy
import com.omniplayer.magnet.StoredVideos
import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import com.omniplayer.magnet.LibraryEntry
import com.omniplayer.magnet.LibraryStore
import com.omniplayer.magnet.TrackPreferenceStore
import androidx.media3.common.C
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

    @Test fun completedStreamingPlaybackHandsOffToVerifiedLocalCopyOnly() {
        assertTrue(CachePlaybackPolicy.handoffCompletedStream(true, true, false, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(false, true, false, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(true, false, false, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(true, true, true, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(true, true, false, false))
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

    @Test fun aviTailProbeDoesNotPreemptSequentialStartupBeforeFirstFrame() {
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece(212, false, 212))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece(212, false, 213))
        assertFalse(CachePlaybackPolicy.prioritizeReadPiece(212, false, 221))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece(212, true, 221))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece(null, false, 221))
        assertTrue(CachePlaybackPolicy.isStartupTailRead(212, 221, 221))
        assertTrue(CachePlaybackPolicy.isStartupTailRead(212, 221, 220))
        assertFalse(CachePlaybackPolicy.isStartupTailRead(212, 221, 219))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece("movie.mp4", 212, false, 221))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece("movie.mkv", 212, false, 217))
        assertFalse(CachePlaybackPolicy.prioritizeReadPiece("movie.avi", 212, false, 221))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece("movie.avi", 212, false, 213))
        assertFalse(CachePlaybackPolicy.isStartupTailRead("movie.mp4", 212, 221, 221))
        assertTrue(CachePlaybackPolicy.isStartupTailRead("movie.avi", 212, 221, 221))
        assertEquals(213, CachePlaybackPolicy.aviStartupReadAheadPiece("movie.avi", 212, 221, 212))
        assertEquals(null, CachePlaybackPolicy.aviStartupReadAheadPiece("movie.mkv", 212, 221, 212))
        assertEquals(null, CachePlaybackPolicy.aviStartupReadAheadPiece("movie.avi", 212, 221, 213))
        assertEquals(null, CachePlaybackPolicy.aviStartupReadAheadPiece("movie.avi", 221, 221, 221))
        assertFalse(CachePlaybackPolicy.canStartAviStream(false, false, false))
        assertFalse(CachePlaybackPolicy.canStartAviStream(true, false, false))
        assertTrue(CachePlaybackPolicy.canStartAviStream(true, true, false))
        assertTrue(CachePlaybackPolicy.canStartAviStream(false, false, true))
    }

    @Test fun audioAndSubtitlePreferencesPersistIndependentlyPerTorrentFile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val taskId = "track-pref-${System.currentTimeMillis()}"
        val audioSignature = TrackPreferenceStore.signature("English AAC", "eng", "mp4a.40.2", 2, 48000)
        val subtitleSignature = TrackPreferenceStore.signature("简体中文", "zh-Hans", "srt")
        TrackPreferenceStore.save(context, taskId, 4, C.TRACK_TYPE_AUDIO, audioSignature, 1)
        TrackPreferenceStore.save(context, taskId, 4, C.TRACK_TYPE_TEXT, subtitleSignature, 2)
        TrackPreferenceStore.save(context, taskId, 5, C.TRACK_TYPE_TEXT, "", -1, "off")
        assertEquals("audio track is restored for the same torrent file", audioSignature,
            TrackPreferenceStore.read(context, taskId, 4, C.TRACK_TYPE_AUDIO)?.signature)
        assertEquals("subtitle track is restored independently", subtitleSignature,
            TrackPreferenceStore.read(context, taskId, 4, C.TRACK_TYPE_TEXT)?.signature)
        assertEquals("subtitle-off choice persists per file", "off",
            TrackPreferenceStore.read(context, taskId, 5, C.TRACK_TYPE_TEXT)?.mode)
        assertEquals(null, TrackPreferenceStore.read(context, taskId, 5, C.TRACK_TYPE_AUDIO))
        val savedAudio = TrackPreferenceStore.read(context, taskId, 4, C.TRACK_TYPE_AUDIO)!!
        val audioSignatures = listOf(
            TrackPreferenceStore.signature("English AAC", "eng", "mp4a.40.2", 2, 48000),
            TrackPreferenceStore.signature("French AAC", "fra", "mp4a.40.2", 2, 48000),
            TrackPreferenceStore.signature("Japanese AAC", "jpn", "mp4a.40.2", 2, 48000)
        )
        assertEquals(0, TrackPreferenceStore.resolveIndex(savedAudio, audioSignatures))
        assertEquals(2, TrackPreferenceStore.resolveIndex(savedAudio, listOf(audioSignatures[2], audioSignatures[1], audioSignatures[0])))
        assertEquals(-1, TrackPreferenceStore.resolveIndex(savedAudio, emptyList()))
        assertEquals(0, TrackPreferenceStore.resolveAudioTrackIndex(null, -1, audioSignatures))
        assertEquals(2, TrackPreferenceStore.resolveAudioTrackIndex(null, 2, audioSignatures))
        assertEquals(1, TrackPreferenceStore.resolveAudioTrackIndex(
            TrackPreferenceStore.Preference("missing-track", 1, "select"), -1, audioSignatures
        ))
        assertEquals(-1, TrackPreferenceStore.resolveAudioTrackIndex(null, -1, emptyList()))
    }

    @Test fun completedNetworkPlaybackCanSwitchToLocalCopyWithoutChangingRequestedPlayState() {
        assertTrue(CachePlaybackPolicy.handoffCompletedStream(true, true, false, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(false, true, false, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(true, false, false, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(true, true, true, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(true, true, false, false))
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
