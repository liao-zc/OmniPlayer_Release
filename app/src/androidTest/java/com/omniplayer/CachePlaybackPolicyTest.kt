package com.omniplayer

import androidx.media3.common.C
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.LibraryStore
import com.omniplayer.magnet.StoredVideos
import com.omniplayer.magnet.TrackPreferenceStore
import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CachePlaybackPolicyTest {
    @Test fun completeFileInDownloadDestinationIsFoundButPartialFileIsNot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "verified-copy-test").apply { deleteRecursively(); mkdirs() }
        try {
            val cache = File(root, "cache").apply { mkdirs() }
            val downloads = File(root, "downloads").apply { mkdirs() }
            val file = TaskFile(0, "movie/movie.mp4", 8L, 8L)
            val task = TorrentTask("local-copy-test", "magnet:?xt=urn:btih:0000000000000000000000000000000000000001", "movie", cache, true)
            task.destination = downloads
            File(downloads, file.path).apply { parentFile?.mkdirs(); writeBytes(ByteArray(8)) }
            assertEquals(File(downloads, file.path).canonicalFile, StoredVideos.verifiedLocalFile(task, file)?.canonicalFile)
            assertEquals(null, StoredVideos.verifiedLocalFile(task, file.copy(done = 7L)))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun audioAndSubtitlePreferencesPersistIndependentlyPerTorrentFile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val taskId = "track-pref-${System.currentTimeMillis()}"
        val audioSignature = TrackPreferenceStore.signature("English AAC", "eng", "mp4a.40.2", 2, 48000)
        val subtitleSignature = TrackPreferenceStore.signature("简体中文", "zh-Hans", "srt")
        TrackPreferenceStore.save(context, taskId, 4, C.TRACK_TYPE_AUDIO, audioSignature, 1)
        TrackPreferenceStore.save(context, taskId, 4, C.TRACK_TYPE_TEXT, subtitleSignature, 2)
        TrackPreferenceStore.save(context, taskId, 5, C.TRACK_TYPE_TEXT, "", -1, "off")
        assertEquals(audioSignature, TrackPreferenceStore.read(context, taskId, 4, C.TRACK_TYPE_AUDIO)?.signature)
        assertEquals(subtitleSignature, TrackPreferenceStore.read(context, taskId, 4, C.TRACK_TYPE_TEXT)?.signature)
        assertEquals("off", TrackPreferenceStore.read(context, taskId, 5, C.TRACK_TYPE_TEXT)?.mode)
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

    @Test fun downloadListKeepsFirstSeenOrderWhenProgressIsUpdated() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("player-settings", 0)
        val before = prefs.getString("download-entries", null)
        val first = "magnet:?xt=urn:btih:0000000000000000000000000000000000000001"
        val second = "magnet:?xt=urn:btih:0000000000000000000000000000000000000002"
        try {
            LibraryStore.updateDownload(context, "first", first, "queued")
            LibraryStore.updateDownload(context, "second", second, "queued")
            LibraryStore.updateDownload(context, "first", first, "downloading", 1, 2)
            assertEquals(listOf(first, second), LibraryStore.readDownloads(context).map { it.source })
        } finally {
            if (before == null) prefs.edit().remove("download-entries").commit()
            else prefs.edit().putString("download-entries", before).commit()
        }
    }
}
