package com.omniplayer

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.runBlocking
import com.omniplayer.core.SettingsStore
import com.omniplayer.settings.SettingsActivity
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.VlcTorrentPlayer
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.magnet.MagnetSettingsStore
import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultDataSource
import java.util.UUID
import com.omniplayer.core.MediaFacts
import com.omniplayer.core.MediaFormats
import com.omniplayer.magnet.LibraryStore
import com.omniplayer.magnet.LibraryEntry
import com.omniplayer.magnet.StoredVideos
import com.omniplayer.magnet.HistoryEntry
import com.omniplayer.magnet.HistoryStore
import com.omniplayer.magnet.MagnetHomeActivity
import com.omniplayer.magnet.TorrentHttpStream
import org.json.JSONArray
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class LifecycleAndTaskDeletionTest {
    @Test fun appDataPathUsesOmniPlayerFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val path = SettingsStore.durableRoot(context, download = true).absolutePath.replace('\\', '/')
        val expected = "/Android/data/com.OmniPlayer/files/Downloads"
        assertTrue("Default download directory must be exactly under $expected: $path", path.endsWith(expected))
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

    @Test fun missingDownloadedTaskFilesDoNotBlockHomeStartup() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val prefs = MagnetSettingsStore.prefs(context)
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
                assertTrue("home startup must not initialize Magnet task state", !TorrentTasks.tasks.containsKey(hash))
                assertTrue("backing task folder remains absent", !missingFolder.exists())

                main.close()
                val settings = ActivityScenario.launch<SettingsActivity>(Intent(context, SettingsActivity::class.java))
                try {
                    assertTrue("opening App settings must not initialize Magnet task state", !TorrentTasks.tasks.containsKey(hash))
                } finally {
                    settings.close()
                }
                val magnet = ActivityScenario.launch<MagnetHomeActivity>(
                    Intent(context, MagnetHomeActivity::class.java).putExtra("open-tab", "搜索")
                )
                try {
                    assertEventually("Magnet feature remains visible after startup") {
                        var visible = false
                        magnet.onActivity {
                            val decor = it.window.decorView
                            visible = decor.isShown && decor.width > 0 && decor.height > 0 && !it.isFinishing
                        }
                        visible
                    }
                    assertTrue("opening Magnet does not recreate a deleted task folder", !missingFolder.exists())
                } finally {
                    magnet.close()
                }
            } finally {
                main.close()
                TorrentTasks.tasks.remove(hash)
                prefs.edit().putString("torrent-tasks", oldTasks).commit()
            }
        }

    @Test fun repeatedPlayerExitAndHomeRecreationRemainInteractive() {
            val app = InstrumentationRegistry.getInstrumentation().targetContext
            runBlocking { (app.applicationContext as com.omniplayer.core.AppStartupBarrier).awaitReady() }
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
                    if (activity is MainActivity || activity is MagnetHomeActivity) resumedHome.set(true)
                }
                override fun onActivityPaused(activity: Activity) { lifecycleTrace += "paused:${activity.javaClass.simpleName}:task=${activity.taskId}"; if (activity is MainActivity || activity is MagnetHomeActivity) resumedHome.set(false) }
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

    private fun assertEventually(label: String, condition: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 15_000L
            while (SystemClock.elapsedRealtime() < deadline) {
                if (condition()) return
                SystemClock.sleep(50)
            }
            assertTrue("Timed out waiting for $label", condition())
        }
}
