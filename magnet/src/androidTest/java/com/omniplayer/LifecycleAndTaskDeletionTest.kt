package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.os.SystemClock
import com.omniplayer.core.MediaFacts
import com.omniplayer.core.MediaFormats
import com.omniplayer.core.SettingsStore
import com.omniplayer.magnet.LibraryStore
import com.omniplayer.magnet.MagnetStoragePaths
import com.omniplayer.magnet.LibraryEntry
import com.omniplayer.magnet.StoredVideos
import com.omniplayer.magnet.HistoryEntry
import com.omniplayer.magnet.HistoryStore
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.magnet.TorrentHttpStream
import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class LifecycleAndTaskDeletionTest {
    @Test fun completedAviMetadataCanBeReadFromTheLocalContainer() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val fixture = java.io.File(context.cacheDir, "fixture_mjpeg.avi")
            InstrumentationRegistry.getInstrumentation().context.assets.open("fixture_mjpeg.avi").use { input ->
                fixture.outputStream().use { output -> input.copyTo(output) }
            }
            try {
                val (durationMs, videoHeight) = MediaFacts.probeLocalFile(fixture)
                assertTrue("AVI duration should come from its container metadata", durationMs in 1_500L..2_500L)
                assertEquals("AVI video height should be readable before first playback frame", 240, videoHeight)
                assertTrue("AVI should use the software decoder directly", MediaFormats.useSoftware(fixture.name))
                assertFalse("AVI should not wait for a hardware-decoder failure before using LibVLC", MediaFormats.shouldRetryWithSoftware(fixture.name))
            } finally { fixture.delete() }
        }

    @Test fun partialAviHeaderProvidesDurationBeforeTheTailIndexIsAvailable() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val instrumentationContext = InstrumentationRegistry.getInstrumentation().context
            val fixture = java.io.File(context.cacheDir, "partial-header-${UUID.randomUUID()}.avi")
            instrumentationContext.assets.open("fixture_mjpeg.avi").use { input ->
                fixture.outputStream().use { output -> input.copyTo(output) }
            }
            try {
                java.io.RandomAccessFile(fixture, "rw").use { it.setLength(4096L) }
                val facts = MediaFacts.probeAviHeader(fixture)
                assertTrue("RIFF AVI main header should expose duration without the trailing index", facts.first in 1_500L..2_500L)
                assertEquals("partial AVI header should expose video dimensions", 240, facts.second)
            } finally { fixture.delete() }
        }

    @Test fun networkAviTailIndexRangeIsServedDuringStartup() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val folder = java.io.File(context.cacheDir, "avi-range-${UUID.randomUUID()}").apply { mkdirs() }
            val task = TorrentTask("b".repeat(40), "magnet:?xt=urn:btih:${"b".repeat(40)}", "AVI range", folder, false).apply {
                streaming = true; sequentialStartupActive = true; streamRangeStart = 10; streamRangeEnd = 30
            }
            val file = TaskFile(0, "movie.avi", 1_000L, 0L)
            val stream = TorrentHttpStream(task, file)
            fun responseStatus(): String {
                val uri = java.net.URI(stream.uri.toString())
                return java.net.Socket(uri.host, uri.port).use { socket ->
                    socket.soTimeout = 3_000
                    socket.getOutputStream().write("GET ${uri.rawPath} HTTP/1.1\r\nHost: ${uri.host}\r\nRange: bytes=950-999\r\nConnection: close\r\n\r\n".toByteArray())
                    java.io.BufferedReader(java.io.InputStreamReader(socket.getInputStream())).readLine()
                }
            }
            try {
                assertEquals("HTTP/1.1 206 Partial Content", responseStatus())
                task.renderedFrameAt = System.currentTimeMillis()
                assertEquals("HTTP/1.1 206 Partial Content", responseStatus())
            } finally {
                stream.close(); folder.deleteRecursively()
            }
        }

    @Test fun startupTailProbeRemainsValidForMkvMp4AviAndOtherContainers() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val folder = java.io.File(context.cacheDir, "container-range-${UUID.randomUUID()}").apply { mkdirs() }
            try {
                listOf("movie.mkv", "movie.mp4", "movie.avi", "movie.mov", "movie.ts", "movie.webm").forEach { name ->
                    val task = TorrentTask(name, "magnet:?xt=urn:btih:${"c".repeat(40)}", name, folder, false).apply {
                        streaming = true; sequentialStartupActive = true; streamRangeStart = 10; streamRangeEnd = 30
                    }
                    val stream = TorrentHttpStream(task, TaskFile(0, name, 1_000L, 0L))
                    try {
                        val uri = java.net.URI(stream.uri.toString())
                        val status = java.net.Socket(uri.host, uri.port).use { socket ->
                            socket.soTimeout = 3_000
                            socket.getOutputStream().write("GET ${uri.rawPath} HTTP/1.1\r\nHost: ${uri.host}\r\nRange: bytes=950-999\r\nConnection: close\r\n\r\n".toByteArray())
                            java.io.BufferedReader(java.io.InputStreamReader(socket.getInputStream())).readLine()
                        }
                        assertEquals("tail metadata probe must stay valid for $name", "HTTP/1.1 206 Partial Content", status)
                        task.renderedFrameAt = System.currentTimeMillis()
                    } finally { stream.close() }
                }
            } finally { folder.deleteRecursively() }
        }

    @Test fun audioTrackAloneCannotMarkVideoAsRenderable() {
            assertFalse("an AVI audio stream without a video frame must remain a playback failure", MediaFormats.hasRenderableTracks("episode.avi", 0, 1))
            assertTrue("a video becomes playable after the decoder reports its picture dimensions", MediaFormats.hasRenderableTracks("episode.avi", 240, 1))
            assertTrue("audio-only content remains playable", MediaFormats.hasRenderableTracks("episode.mp3", 0, 1))
        }

    @Test fun torrentParseResultFavoriteIsDistinctAndReopensInParseMode() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val prefs = SettingsStore.prefs(context)
            val oldFavorites = prefs.getString("favorite-entries", "[]") ?: "[]"
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val source = "magnet:?xt=urn:btih:$hash&dn=multi-file-fixture"
            try {
                LibraryStore.addTorrentFavorite(context, "My saved parse", source)
                assertTrue(LibraryStore.isTorrentFavorite(context, source))
                assertEquals("My saved parse", LibraryStore.readFavorites(context).first { it.favoriteScope == "torrent" }.title)
                LibraryStore.addFavorite(context, "video-1.avi", "$source&so=0")
                assertTrue("group and file favorites are stored as separate entries", LibraryStore.readFavorites(context).count { it.source.contains(hash, true) } == 2)
                assertTrue(LibraryStore.readFavorites(context).any { it.favoriteScope == "torrent" })
                LibraryStore.removeTorrentFavorite(context, source)
                assertFalse(LibraryStore.isTorrentFavorite(context, source))
                assertTrue("removing the group favorite preserves the individual video favorite", LibraryStore.readFavorites(context).any { it.favoriteScope == "file" && it.title == "video-1.avi" })
            } finally {
                prefs.edit().putString("favorite-entries", oldFavorites).commit()
            }
        }

    @Test fun explicitDeleteMarkerSurvivesLibraryRefreshUntilDownloadIsRequested() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val source = "magnet:?xt=urn:btih:$hash"
            val folder = MagnetStoragePaths.taskFolder(context, download = true, id = hash)
            val task = TorrentTask(hash, source, "persistent-delete-fixture", folder, download = true).apply {
                selected = setOf(0); complete = true; files = listOf(TaskFile(0, "fixture.mp4", 16, 16))
            }
            TorrentTasks.tasks[hash] = task
            try {
                assertNull(StoredVideos.delete(context, "???", setOf(source), deleteData = false))
                assertTrue(TorrentTasks.wasExplicitlyDeleted(context, hash))
                LibraryStore.updateDownload(context, task.title, source, "????", 8, 16)
                TorrentTasks.persist()
                assertFalse(LibraryStore.readDownloads(context).any { TorrentTasks.taskIdForSource(it.source) == hash })
                assertFalse(org.json.JSONArray(SettingsStore.prefs(context).getString("torrent-tasks", "[]")).let { rows ->
                    (0 until rows.length()).any { rows.getJSONObject(it).optString("id") == hash }
                })
                assertEventually("preserve-data task removal") { hash !in TorrentTasks.tasks }
                assertTrue("preserve-data deletion leaves user media in place", folder.exists())
            } finally {
                TorrentTasks.tasks.remove(hash)
                LibraryStore.removeTaskDownloads(context, hash)
                val markers = SettingsStore.prefs(context).getStringSet("explicitly-deleted-task-ids", emptySet()).orEmpty().toMutableSet().also { it.remove(hash) }
                SettingsStore.prefs(context).edit().putStringSet("explicitly-deleted-task-ids", markers).commit()
                folder.deleteRecursively()
            }
        }

    @Test fun downloadActiveStateMatchesControlsAcrossPauseAndResume() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val task = TorrentTask("b".repeat(40), "magnet:?xt=urn:btih:${"b".repeat(40)}", "state-fixture", context.cacheDir, true).apply { queued = false }
            assertTrue(TorrentTasks.isDownloading(task))
            task.paused = true
            assertFalse(TorrentTasks.isDownloading(task))
            task.paused = false
            task.queued = true
            assertFalse(TorrentTasks.isDownloading(task))
            task.queued = false
            assertTrue(TorrentTasks.isDownloading(task))
            task.complete = true
            assertFalse(TorrentTasks.isDownloading(task))
        }

    @Test fun deletedDownloadIsRemovedBeforeTaskCleanupAndCannotBeRestoredByRefresh() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val source = "magnet:?xt=urn:btih:$hash"
            val folder = MagnetStoragePaths.taskFolder(context, download = true, id = hash)
            val task = TorrentTask(hash, source, "delete-refresh-fixture", folder, download = true).apply {
                retainedCache = true
                complete = true
                files = listOf(TaskFile(0, "fixture.mp4", 64, 64))
                selected = setOf(0)
                total = 64
                done = 64
            }
            TorrentTasks.tasks[hash] = task
            LibraryStore.updateDownload(context, task.title, source, "完成", 64, 64)
            try {
                assertNull(StoredVideos.delete(context, "下载", setOf(source), deleteData = true))
                assertTrue(task.clearing || hash !in TorrentTasks.tasks)
                assertFalse(LibraryStore.readDownloads(context).any { TorrentTasks.taskIdForSource(it.source) == hash })
                StoredVideos.sync(context, task)
                assertFalse(LibraryStore.readDownloads(context).any { TorrentTasks.taskIdForSource(it.source) == hash })
                assertEventually("asynchronous task file cleanup") { hash !in TorrentTasks.tasks }
            } finally {
                TorrentTasks.tasks.remove(hash)
                LibraryStore.removeTaskDownloads(context, hash)
                folder.deleteRecursively()
            }
        }

    @Test fun permanentDeleteKeepsOrphanedDownloadVisibleInTrash() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val source = "magnet:?xt=urn:btih:$hash&dn=orphaned-fixture.mp4"
            val siblingSource = "magnet:?xt=urn:btih:$hash&so=1&dn=orphaned-sibling.mp4"
            val title = "orphaned-fixture.mp4"
            TorrentTasks.tasks.remove(hash)
            LibraryStore.updateDownload(context, title, source, "下载完成", 128, 128)
            LibraryStore.updateDownload(context, "orphaned-sibling.mp4", siblingSource, "下载完成", 256, 256)
            try {
                assertNull(StoredVideos.delete(context, "下载", setOf(source), deleteData = true))
                assertFalse(LibraryStore.readDownloads(context).any { TorrentTasks.taskIdForSource(it.source) == hash })
                val trashEntry = StoredVideos.trash(context).single { it.source == source }
                assertEquals(title, trashEntry.title)
                assertEquals("本机文件已删除，资源可重新下载", trashEntry.status)
                assertEquals(0L, trashEntry.downloadedBytes)
            } finally {
                StoredVideos.purge(context, source)
                StoredVideos.purge(context, siblingSource)
                LibraryStore.removeDownload(context, source)
                TorrentTasks.tasks.remove(hash)
            }
        }

    @Test fun updatingAnotherTorrentFileKeepsPreviouslyDownloadedLibraryEntry() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val magnet = "magnet:?xt=urn:btih:$hash"
            val task = TorrentTask(hash, magnet, "independent-download-fixture", MagnetStoragePaths.taskFolder(context, true, hash), true).apply {
                files = emptyList()
            }
            TorrentTasks.tasks[hash] = task
            try {
                LibraryStore.updateDownload(context, task.title, magnet, "旧版任务记录", 0, 160)
                task.files = listOf(TaskFile(0, "first.mp4", 64, 64), TaskFile(1, "second.mp4", 96, 96))
                task.selected = setOf(0)
                LibraryStore.updateDownload(context, task.title, magnet, "完成", 64, 64)
                task.selected = setOf(1)
                LibraryStore.updateDownload(context, task.title, magnet, "完成", 96, 96)

                val entries = LibraryStore.readDownloads(context).filter { TorrentTasks.taskIdForSource(it.source) == hash }
                assertEquals(setOf(0, 1), entries.mapNotNull { Regex("[?&]so=(\\d+)").find(it.source)?.groupValues?.get(1)?.toIntOrNull() }.toSet())
                assertTrue(entries.all { Regex("(?i)[?&]so=\\d+").containsMatchIn(it.source) })
                assertTrue(entries.any { it.source.contains("so=0") && it.downloadedBytes == 64L })
                assertTrue(entries.any { it.source.contains("so=1") && it.downloadedBytes == 96L })
            } finally {
                TorrentTasks.tasks.remove(hash)
                LibraryStore.removeTaskDownloads(context, hash)
            }
        }

    @Test fun deletingOnlyKnownFilePreservesUnindexedSiblingAndTorrentTask() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val magnet = "magnet:?xt=urn:btih:$hash"
            val source = "$magnet&so=0&dn=fixture.mp4"
            val folder = MagnetStoragePaths.taskFolder(context, download = true, id = hash)
            val metadata = java.io.File(context.filesDir, "$hash.torrent")
            val task = TorrentTask(hash, magnet, "delete-last-file-fixture", folder, download = true).apply {
                files = listOf(TaskFile(0, "fixture.mp4", 64, 64))
                selected = setOf(0)
                complete = true
                total = 64
                done = 64
            }
            folder.mkdirs()
            java.io.File(folder, "fixture.mp4").writeBytes(ByteArray(64) { it.toByte() })
            java.io.File(folder, "unindexed-sibling.mp4").writeBytes(ByteArray(96) { it.toByte() })
            metadata.writeText("fixture metadata")
            SettingsStore.prefs(context).edit().putString("peers-$hash", "[]").commit()
            TorrentTasks.tasks[hash] = task
            LibraryStore.updateDownload(context, "fixture.mp4", source, "下载完成", 64, 64)
            HistoryStore.record(context, "下载", HistoryEntry("fixture.mp4", source, System.currentTimeMillis()))
            try {
                assertNull(StoredVideos.delete(context, "下载", setOf(source), deleteData = true))
                assertEventually("single-file delete preserves sibling and task metadata") {
                    hash in TorrentTasks.tasks && !java.io.File(folder, "fixture.mp4").exists() &&
                        java.io.File(folder, "unindexed-sibling.mp4").isFile && folder.isDirectory && metadata.isFile &&
                        SettingsStore.prefs(context).contains("peers-$hash") && !task.stopping
                }
            } finally {
                TorrentTasks.tasks.remove(hash)
                TorrentTasks.persist()
                LibraryStore.removeTaskDownloads(context, hash)
                LibraryStore.removeTaskCaches(context, hash)
                HistoryStore.removeTaskDownloads(context, hash)
                SettingsStore.prefs(context).edit().remove("peers-$hash").apply()
                folder.deleteRecursively()
                metadata.delete()
            }
        }

    @Test fun emptyingTrashWithSingleIndexedFilePreservesSiblingAndTorrentTask() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val magnet = "magnet:?xt=urn:btih:$hash"
            val source = "$magnet&so=0&dn=fixture.mp4"
            val folder = MagnetStoragePaths.taskFolder(context, download = true, id = hash)
            val task = TorrentTask(hash, magnet, "trash-single-file-fixture", folder, download = true).apply {
                files = listOf(TaskFile(0, "fixture.mp4", 64, 64))
                selected = setOf(0)
                complete = true
            }
            folder.mkdirs()
            java.io.File(folder, "fixture.mp4").writeBytes(ByteArray(64))
            java.io.File(folder, "unindexed-sibling.mp4").writeBytes(ByteArray(96))
            TorrentTasks.tasks[hash] = task
            val trashPrefs = context.getSharedPreferences("magnet-download-trash", android.content.Context.MODE_PRIVATE)
            trashPrefs.edit().putString("completed", JSONArray().put(JSONObject()
                .put("title", "fixture.mp4").put("source", source).put("status", "complete")
                .put("bytes", 64).put("total", 64).put("time", System.currentTimeMillis())).toString()).commit()
            try {
                StoredVideos.emptyTrash(context)
                assertEventually("emptying trash deletes only indexed file") {
                    hash in TorrentTasks.tasks && !java.io.File(folder, "fixture.mp4").exists() &&
                        java.io.File(folder, "unindexed-sibling.mp4").isFile && !task.stopping
                }
            } finally {
                TorrentTasks.tasks.remove(hash)
                TorrentTasks.persist()
                LibraryStore.removeTaskDownloads(context, hash)
                trashPrefs.edit().remove("completed").apply()
                folder.deleteRecursively()
            }
        }

    @Test fun deletingOneSelectedFileKeepsOtherFilesInSameTorrent() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val magnet = "magnet:?xt=urn:btih:$hash"
            val firstSource = "$magnet&so=0&dn=first.mp4"
            val folder = MagnetStoragePaths.taskFolder(context, download = true, id = hash)
            val metadata = java.io.File(context.filesDir, "$hash.torrent")
            val task = TorrentTask(hash, magnet, "delete-single-file-fixture", folder, download = true).apply {
                files = listOf(TaskFile(0, "first.mp4", 64, 64), TaskFile(1, "second.mp4", 96, 96))
                selected = setOf(0)
                complete = true
                total = 64
                done = 64
            }
            folder.mkdirs()
            java.io.File(folder, "first.mp4").writeBytes(ByteArray(64) { it.toByte() })
            java.io.File(folder, "second.mp4").writeBytes(ByteArray(96) { it.toByte() })
            metadata.writeText("fixture metadata")
            TorrentTasks.tasks[hash] = task
            LibraryStore.updateDownload(context, "first.mp4", firstSource, "下载完成", 64, 64)
            try {
                assertNull(StoredVideos.delete(context, "下载", setOf(firstSource), deleteData = true))
                assertEventually("single-file deletion preserves the torrent task and sibling") {
                    hash in TorrentTasks.tasks && !java.io.File(folder, "first.mp4").exists() &&
                        java.io.File(folder, "second.mp4").isFile && metadata.isFile && 0 in task.deletedFiles && !task.stopping
                }
            } finally {
                TorrentTasks.tasks.remove(hash)
                TorrentTasks.persist()
                LibraryStore.removeTaskDownloads(context, hash)
                LibraryStore.removeTaskCaches(context, hash)
                HistoryStore.removeTaskDownloads(context, hash)
                folder.deleteRecursively()
                metadata.delete()
            }
        }

    @Test fun deletingLastFileRemovesOnlyItsEmptyTaskFolder() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val magnet = "magnet:?xt=urn:btih:$hash"
            val source = "$magnet&so=0&dn=only.mp4"
            val folder = MagnetStoragePaths.taskFolder(context, download = true, id = hash)
            val parent = folder.parentFile!!
            val metadata = java.io.File(context.filesDir, "$hash.torrent")
            val task = TorrentTask(hash, magnet, "delete-last-file-folder-fixture", folder, download = true).apply {
                files = listOf(TaskFile(0, "only.mp4", 64, 64))
                selected = setOf(0)
                complete = true
                total = 64
                done = 64
            }
            folder.mkdirs()
            java.io.File(folder, "only.mp4").writeBytes(ByteArray(64))
            metadata.writeText("fixture metadata")
            TorrentTasks.tasks[hash] = task
            LibraryStore.updateDownload(context, "only.mp4", source, "complete", 64, 64)
            try {
                assertNull(StoredVideos.delete(context, "\u4e0b\u8f7d", setOf(source), deleteData = true))
                assertEventually("last file deletion removes its empty owned task folder") {
                    0 in task.deletedFiles && !folder.exists() && parent.isDirectory && metadata.isFile && !task.stopping
                }
            } finally {
                TorrentTasks.tasks.remove(hash)
                TorrentTasks.persist()
                LibraryStore.removeTaskDownloads(context, hash)
                LibraryStore.removeTaskCaches(context, hash)
                HistoryStore.removeTaskDownloads(context, hash)
                folder.deleteRecursively()
                metadata.delete()
            }
        }

    @Test fun removingOneFileFromLibraryPreservesSiblingAndDoesNotCancelTorrent() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val magnet = "magnet:?xt=urn:btih:$hash"
            val firstSource = "$magnet&so=0&dn=first.mp4"
            val folder = MagnetStoragePaths.taskFolder(context, download = true, id = hash)
            val task = TorrentTask(hash, magnet, "remove-single-file-fixture", folder, download = true).apply {
                retainedCache = true
                files = listOf(TaskFile(0, "first.mp4", 64, 64), TaskFile(1, "second.mp4", 96, 96))
                selected = setOf(0)
                complete = true
            }
            folder.mkdirs()
            java.io.File(folder, "first.mp4").writeBytes(ByteArray(64) { it.toByte() })
            java.io.File(folder, "second.mp4").writeBytes(ByteArray(96) { it.toByte() })
            TorrentTasks.tasks[hash] = task
            LibraryStore.saveCache(context, LibraryEntry("first.mp4", firstSource, "下载完成", 64, 64))
            try {
                assertNull(StoredVideos.delete(context, "缓存", setOf(firstSource), deleteData = false))
                assertTrue("removing one file from the library must keep its torrent task", hash in TorrentTasks.tasks)
                assertTrue("remove without disk deletion must preserve the target bytes", java.io.File(folder, "first.mp4").isFile)
                assertTrue("the sibling file must remain available", java.io.File(folder, "second.mp4").isFile)
                assertTrue("the file is deselected without deleting the task", task.selected.isEmpty())
                assertTrue("the whole torrent must not be marked deleted", !TorrentTasks.wasExplicitlyDeleted(context, hash))
            } finally {
                TorrentTasks.tasks.remove(hash)
                TorrentTasks.persist()
                LibraryStore.removeTaskDownloads(context, hash)
                LibraryStore.removeTaskCaches(context, hash)
                HistoryStore.removeTaskDownloads(context, hash)
                folder.deleteRecursively()
            }
        }

    @Test fun deletingOneFileFromPlayerWaitsForPlayerAndPreservesSibling() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            
            TorrentTasks.initialize(context)
            val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
            val magnet = "magnet:?xt=urn:btih:$hash"
            val folder = MagnetStoragePaths.taskFolder(context, download = true, id = hash)
            val metadata = java.io.File(context.filesDir, "$hash.torrent")
            val task = TorrentTask(hash, magnet, "player-single-file-delete-fixture", folder, download = true).apply {
                files = listOf(TaskFile(0, "first.mp4", 64, 64), TaskFile(1, "second.mp4", 96, 96))
                selected = setOf(0, 1)
                complete = true
                viewers = 1
            }
            folder.mkdirs()
            java.io.File(folder, "first.mp4").writeBytes(ByteArray(64) { it.toByte() })
            java.io.File(folder, "second.mp4").writeBytes(ByteArray(96) { it.toByte() })
            metadata.writeText("fixture metadata")
            TorrentTasks.tasks[hash] = task
            try {
                TorrentTasks.deleteFileWhenDetached(task, 0)
                SystemClock.sleep(150)
                assertTrue("file deletion must wait until its player detaches", java.io.File(folder, "first.mp4").isFile)
                assertTrue("sibling must remain available while player is attached", java.io.File(folder, "second.mp4").isFile)

                task.viewers = 0
                assertEventually("player file delete preserves the sibling and torrent metadata") {
                    0 in task.deletedFiles && !java.io.File(folder, "first.mp4").exists() &&
                        java.io.File(folder, "second.mp4").isFile && metadata.isFile && hash in TorrentTasks.tasks && !task.stopping
                }
            } finally {
                task.viewers = 0
                TorrentTasks.tasks.remove(hash)
                TorrentTasks.persist()
                LibraryStore.removeTaskDownloads(context, hash)
                LibraryStore.removeTaskCaches(context, hash)
                HistoryStore.removeTaskDownloads(context, hash)
                folder.deleteRecursively()
                metadata.delete()
            }
        }

    private fun assertEventually(label: String, condition: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 15_000L
            while (SystemClock.elapsedRealtime() < deadline) {
                if (condition()) return
                SystemClock.sleep(50)
            }
            assertTrue("Timed out waiting for $label", condition())
        }
}
