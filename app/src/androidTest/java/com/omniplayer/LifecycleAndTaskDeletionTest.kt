package com.omniplayer

import com.omniplayer.magnet.model.*

import android.Manifest
import android.content.Intent
import android.app.Activity
import android.app.Application
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.runBlocking
import com.omniplayer.core.SettingsStore
import com.omniplayer.core.MediaFacts
import com.omniplayer.core.MediaFormats
import com.omniplayer.magnet.LibraryStore
import com.omniplayer.magnet.LibraryEntry
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.VlcTorrentPlayer
import com.omniplayer.magnet.StoredVideos
import com.omniplayer.magnet.HistoryEntry
import com.omniplayer.magnet.HistoryStore
import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.magnet.TorrentHttpStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultDataSource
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

    @Test fun completedAviRendersAndPlaysToEndWithLibVlcPlayer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val instrumentationContext = InstrumentationRegistry.getInstrumentation().context
        val folder = java.io.File(context.cacheDir, "vlc-avi-${UUID.randomUUID()}").apply { mkdirs() }
        val mediaFile = java.io.File(folder, "fixture_mjpeg.avi")
        instrumentationContext.assets.open("fixture_mjpeg.avi").use { input -> mediaFile.outputStream().use { input.copyTo(it) } }
        val terminalState = CountDownLatch(1)
        val playbackEnded = CountDownLatch(1)
        val frameReady = AtomicBoolean(false)
        val failureMessage = AtomicReference<String?>()
        val playerRef = AtomicReference<VlcTorrentPlayer?>()
        val viewRef = AtomicReference<androidx.media3.ui.PlayerView?>()
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                val row = TaskFile(0, mediaFile.name, mediaFile.length(), mediaFile.length())
                val task = TorrentTask("a".repeat(40), "magnet:?xt=urn:btih:${"a".repeat(40)}", "AVI fixture", folder, false).apply {
                    files = listOf(row); selected = setOf(0); complete = true
                }
                val player = VlcTorrentPlayer(activity, task, row, readVerifiedLocalFile = true)
                player.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { frameReady.set(true); terminalState.countDown() }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) playbackEnded.countDown()
                    }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failureMessage.set(error.message); terminalState.countDown() }
                })
                val view = androidx.media3.ui.PlayerView(activity)
                view.player = player
                activity.findViewById<ViewGroup>(android.R.id.content).addView(view, FrameLayout.LayoutParams(640, 480))
                playerRef.set(player); viewRef.set(view)
                player.prepare(); player.play()
            }
            assertTrue("AVI produced neither a video frame nor a decoder response", terminalState.await(20, TimeUnit.SECONDS))
            assertTrue("AVI must render video instead of accepting an audio-only/decode failure: ${failureMessage.get()}", frameReady.get())
            scenario.onActivity {
                assertTrue("AVI dimensions must reach playback controls", (playerRef.get()?.videoSize?.height ?: 0) > 0)
                assertTrue("AVI duration must reach playback controls", (playerRef.get()?.duration ?: 0L) > 0L)
            }
            assertTrue("AVI playback should reach its end instead of stalling mid-file", playbackEnded.await(25, TimeUnit.SECONDS))
            scenario.onActivity {
                val player = playerRef.get()!!
                assertTrue("AVI end position should be within one second of its duration", player.duration - player.currentPosition in 0L..1_000L)
            }
        } finally {
            scenario.onActivity { viewRef.getAndSet(null)?.player = null; playerRef.getAndSet(null)?.release() }
            scenario.close()
            folder.deleteRecursively()
        }
    }

    @Test fun completedH264FileRendersVideoThroughTheProductionMedia3Path() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val instrumentationContext = InstrumentationRegistry.getInstrumentation().context
        val folder = java.io.File(context.cacheDir, "avi-playback-${UUID.randomUUID()}").apply { mkdirs() }
        val mediaFile = java.io.File(folder, "fixture_h264.mp4")
        instrumentationContext.assets.open("fixture_h264.mp4").use { input -> mediaFile.outputStream().use { input.copyTo(it) } }
        val renderedFrame = CountDownLatch(1)
        val videoSizeReady = CountDownLatch(1)
        val playerRef = AtomicReference<ExoPlayer?>()
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                val surface = androidx.media3.ui.PlayerView(activity)
                activity.findViewById<ViewGroup>(android.R.id.content).addView(surface, FrameLayout.LayoutParams(640, 480))
                val player = ExoPlayer.Builder(activity)
                    .setRenderersFactory(androidx.media3.exoplayer.DefaultRenderersFactory(activity).setEnableDecoderFallback(true))
                    .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(activity)))
                    .build()
                player.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { renderedFrame.countDown() }
                    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) { if (videoSize.height > 0) videoSizeReady.countDown() }
                })
                playerRef.set(player)
                surface.player = player
                player.setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(mediaFile)))
                player.prepare()
                player.play()
            }
            assertTrue("MP4 should expose a video track", videoSizeReady.await(15, TimeUnit.SECONDS))
            assertTrue("MP4 should render a video frame", renderedFrame.await(15, TimeUnit.SECONDS))
            scenario.onActivity {
                assertEquals("MP4 video dimensions should be reported", 240, playerRef.get()?.videoSize?.height)
                assertTrue("MP4 duration should be available to controls", (playerRef.get()?.duration ?: 0L) in 1_500L..2_500L)
            }
        } finally {
            scenario.onActivity { playerRef.getAndSet(null)?.release() }
            scenario.close()
            folder.deleteRecursively()
        }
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

    @Test fun missingDownloadedTaskFilesDoNotBlockHomeStartup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val oldTasks = prefs.getString("torrent-tasks", "[]") ?: "[]"
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val missingFolder = java.io.File(context.cacheDir, "manually-deleted-$hash")
        missingFolder.deleteRecursively()
        val deletedDownload = JSONObject()
            .put("id", hash)
            .put("source", "magnet:?xt=urn:btih:$hash")
            .put("title", "manually-deleted-fixture")
            .put("folder", missingFolder.absolutePath)
            .put("download", true)
            .put("retainedCache", true)
            .put("selected", JSONArray().put(0))
            .put("files", JSONArray().put(JSONObject().put("index", 0).put("path", "deleted.mp4").put("size", 128).put("done", 64)))
        prefs.edit().putString("torrent-tasks", JSONArray(oldTasks).put(deletedDownload).toString()).commit()
        val main = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            assertEventually("home startup with a manually removed download folder") {
                var initialized = false
                main.onActivity { initialized = it.startupInitializedForTest && !it.isFinishing }
                initialized
            }
            assertTrue("missing-file task data should not block startup", TorrentTasks.tasks.containsKey(hash))
            assertTrue("backing task folder remains absent", !missingFolder.exists())
        } finally {
            main.close()
            TorrentTasks.tasks.remove(hash)
            prefs.edit().putString("torrent-tasks", oldTasks).commit()
        }
    }

    @Test fun explicitDeleteMarkerSurvivesLibraryRefreshUntilDownloadIsRequested() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val source = "magnet:?xt=urn:btih:$hash"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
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

    @Test fun appDataPathUsesOmniPlayerFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val path = SettingsStore.durableRoot(context, download = true).absolutePath.replace('\\', '/')
        val expected = "/Android/data/com.OmniPlayer/files/Downloads"
        assertTrue("Default download directory must be exactly under $expected: $path", path.endsWith(expected))
    }

    @Test fun repeatedPlayerExitAndHomeRecreationRemainInteractive() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { (app.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val main = ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java))
        val resumedPlayer = AtomicReference<PlayerActivity?>()
        val resumedHome = AtomicBoolean(main.state.isAtLeast(Lifecycle.State.RESUMED))
        val lifecycleTrace = Collections.synchronizedList(mutableListOf<String>())
        val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) { lifecycleTrace += "created:${activity.javaClass.simpleName}:task=${activity.taskId}" }
            override fun onActivityStarted(activity: Activity) { lifecycleTrace += "started:${activity.javaClass.simpleName}:task=${activity.taskId}" }
            override fun onActivityResumed(activity: Activity) {
                lifecycleTrace += "resumed:${activity.javaClass.simpleName}:task=${activity.taskId}"
                if (activity is PlayerActivity) resumedPlayer.set(activity)
                if (activity is MainActivity) resumedHome.set(true)
            }
            override fun onActivityPaused(activity: Activity) { lifecycleTrace += "paused:${activity.javaClass.simpleName}:task=${activity.taskId}"; if (activity is MainActivity) resumedHome.set(false) }
            override fun onActivityStopped(activity: Activity) { lifecycleTrace += "stopped:${activity.javaClass.simpleName}:task=${activity.taskId}" }
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) { lifecycleTrace += "destroyed:${activity.javaClass.simpleName}:task=${activity.taskId}"; if (activity is PlayerActivity) resumedPlayer.compareAndSet(activity, null) }
        }
        (app.applicationContext as Application).registerActivityLifecycleCallbacks(lifecycleCallbacks)
        try {
            assertEventually("home storage bootstrap") {
                var ready = false
                main.onActivity { ready = it.startupInitializedForTest }
                ready
            }
            repeat(3) {
                main.onActivity { activity ->
                    activity.startActivity(Intent(activity, PlayerActivity::class.java)
                        .putExtra("source", "magnet:?xt=urn:btih:0000000000000000000000000000000000000000")
                        .putExtra("title", "lifecycle-regression-fixture"))
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                assertEventually("player Activity resumed") { resumedPlayer.get() != null }
                // Window focus is unreliable with the headless emulator's
                // software renderer. The lifecycle callback already confirms
                // that Android resumed the player; wait for UI idle before
                // finishing it so this test checks navigation, not EGL focus.
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                InstrumentationRegistry.getInstrumentation().runOnMainSync { resumedPlayer.get()?.finish() }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                assertEventually("player Activity destroyed after back") { resumedPlayer.get() == null }
                main.onActivity { activity ->
                    assertFalse("home Activity finished after player back", activity.isFinishing)
                    assertTrue("home storage bootstrap did not complete", activity.startupInitializedForTest)
                }
                try {
                    assertEventually("home Activity resumed after player back") {
                        resumedHome.get() && main.state.isAtLeast(Lifecycle.State.RESUMED)
                    }
                    assertEventually("home content visible after player back") {
                        var visible = false
                        main.onActivity {
                            val decor = it.window.decorView
                            visible = decor.isShown && decor.width > 0 && decor.height > 0 && !it.isFinishing
                        }
                        visible
                    }
                } catch (failure: AssertionError) {
                    var homeState = "unavailable"
                    runCatching { main.onActivity { homeState = "finishing=${it.isFinishing},task=${it.taskId}" } }
                    throw AssertionError("${failure.message}; scenario=${main.state}; home=$homeState; lifecycle=${lifecycleTrace.toList().joinToString()}", failure)
                }
            }
            main.recreate()
            assertEventually("recreated home storage bootstrap") {
                var ready = false
                main.onActivity { ready = it.startupInitializedForTest }
                ready
            }
        } finally {
            (app.applicationContext as Application).unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
            main.close()
        }
    }

    @Test fun deletedDownloadIsRemovedBeforeTaskCleanupAndCannotBeRestoredByRefresh() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val source = "magnet:?xt=urn:btih:$hash"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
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
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val magnet = "magnet:?xt=urn:btih:$hash"
        val task = TorrentTask(hash, magnet, "independent-download-fixture", SettingsStore.taskFolder(context, true, hash), true).apply {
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
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val magnet = "magnet:?xt=urn:btih:$hash"
        val source = "$magnet&so=0&dn=fixture.mp4"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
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
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val magnet = "magnet:?xt=urn:btih:$hash"
        val source = "$magnet&so=0&dn=fixture.mp4"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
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
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val magnet = "magnet:?xt=urn:btih:$hash"
        val firstSource = "$magnet&so=0&dn=first.mp4"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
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
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val magnet = "magnet:?xt=urn:btih:$hash"
        val source = "$magnet&so=0&dn=only.mp4"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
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
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val magnet = "magnet:?xt=urn:btih:$hash"
        val firstSource = "$magnet&so=0&dn=first.mp4"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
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
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val magnet = "magnet:?xt=urn:btih:$hash"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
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
