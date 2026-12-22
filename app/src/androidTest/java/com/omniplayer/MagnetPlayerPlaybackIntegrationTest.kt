package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Intent
import android.graphics.Bitmap
import android.view.TextureView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.TorrentBlockWaitTimeoutException
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import com.omniplayer.core.media.PlaybackControlsPolicy
import com.omniplayer.core.media.PlayerControlsLayoutPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MagnetPlayerPlaybackIntegrationTest {


    @Test fun seekingMagnetPlaybackKeepsPlayingAndAdvancesPastTarget() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val id = UUID.randomUUID().toString().replace("-", "").padEnd(40, 'c').take(40)
        val source = "magnet:?xt=urn:btih:$id&so=0"
        val folder = File(context.cacheDir, "seek-playback-$id").apply { mkdirs() }
        val mediaFile = File(folder, "fixture_h264.mp4")
        InstrumentationRegistry.getInstrumentation().context.assets.open("fixture_h264.mp4").use { input ->
            mediaFile.outputStream().use { input.copyTo(it) }
        }
        TorrentTasks.initialize(context)
        val file = TaskFile(0, mediaFile.name, mediaFile.length(), mediaFile.length())
        TorrentTasks.tasks[id] = TorrentTask(id, source, "Seek playback fixture", folder, false).apply {
            files = listOf(file)
            selected = setOf(0)
            playingIndex = 0
            complete = true
            queued = false
        }
        val scenario = ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java)
            .putExtra("source", source).putExtra("title", "Seek playback fixture").putExtra("mode", "play"))
        try {
            var activePlayer: Player? = null
            assertTrue("The local MP4 must render before seeking", waitForVideoFrame(scenario) { _, current ->
                activePlayer = current
            })
            scenario.onActivity { activity ->
                val current = activePlayer!!
                current.setPlaybackSpeed(0.5f)
                PlayerActivity::class.java.getDeclaredMethod(
                    "seekWithPriority", Player::class.java, Long::class.javaPrimitiveType
                ).apply { isAccessible = true }.invoke(activity, current, 500L)
                assertTrue("Seeking must preserve the active play intent", current.playWhenReady)
            }

            val deadline = System.currentTimeMillis() + 4_000L
            var advanced = false
            while (System.currentTimeMillis() < deadline && !advanced) {
                scenario.onActivity { advanced = activePlayer!!.currentPosition >= 650L }
                if (!advanced) Thread.sleep(50L)
            }
            assertTrue("Playback must continue past the seek target", advanced)
        } finally {
            scenario.close()
            TorrentTasks.tasks.remove(id)
            folder.deleteRecursively()
        }
    }

    @Test fun fullscreenControlTimerResetsOnInputAndEmbeddedControlsStayVisible() {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val scenario = ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java).putExtra("source", "invalid"))
            try {
                scenario.onActivity { activity ->
                    PlayerActivity::class.java.getDeclaredMethod("changeFullscreen", Boolean::class.javaPrimitiveType)
                        .apply { isAccessible = true }.invoke(activity, true)
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                Thread.sleep(PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS / 2 + 100L)
                scenario.onActivity { activity ->
                    assertTrue("Fullscreen controls start visible", controlsVisible(activity))
                    PlayerActivity::class.java.getDeclaredMethod("showEmbeddedControls")
                        .apply { isAccessible = true }.invoke(activity)
                }
                Thread.sleep(PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS / 2 + 100L)
                scenario.onActivity { activity ->
                    assertTrue("Input must reset the hide deadline", controlsVisible(activity))
                }
                Thread.sleep(PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS / 2 + 150L)
                scenario.onActivity { activity ->
                    assertFalse("Controls hide after two seconds without more input", controlsVisible(activity))
                    PlayerActivity::class.java.getDeclaredMethod("changeFullscreen", Boolean::class.javaPrimitiveType)
                        .apply { isAccessible = true }.invoke(activity, false)
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                Thread.sleep(PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS + 250L)
                scenario.onActivity { activity ->
                    assertTrue("Embedded controls do not auto-hide", controlsVisible(activity))
                }
            } finally {
                scenario.close()
            }
        }

    @Test fun magnetFullscreenToggleKeepsTheSameSurfaceAndPlayerState() {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val id = UUID.randomUUID().toString().replace("-", "").padEnd(40, 'a').take(40)
            val source = "magnet:?xt=urn:btih:$id&so=0"
            val folder = File(context.cacheDir, "fullscreen-surface-$id").apply { mkdirs() }
            val media = File(folder, "fixture_mjpeg.avi")
            InstrumentationRegistry.getInstrumentation().context.assets.open("fixture_mjpeg.avi").use { input ->
                media.outputStream().use { input.copyTo(it) }
            }
            TorrentTasks.initialize(context)
            val row = TaskFile(0, media.name, media.length(), media.length())
            TorrentTasks.tasks[id] = TorrentTask(id, source, "Fullscreen surface fixture", folder, false).apply {
                files = listOf(row)
                selected = setOf(0)
                playingIndex = 0
                complete = true
                queued = false
            }
            val scenario = ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java)
                .putExtra("source", source).putExtra("title", "Fullscreen surface fixture").putExtra("mode", "play"))
            try {
                var originalView: PlayerView? = null
                var originalPlayer: Player? = null
                var originalTexture: TextureView? = null
                var originalSurfaceTexture: android.graphics.SurfaceTexture? = null
                var originalTextureParent: android.view.ViewParent? = null
                val rendered = waitForVideoFrame(scenario) { view, active ->
                    originalView = view
                    originalPlayer = active
                    originalTexture = view.videoSurfaceView as? TextureView
                    originalSurfaceTexture = originalTexture?.surfaceTexture
                    originalTextureParent = originalTexture?.parent
                }
                assertTrue("The local AVI must render before fullscreen transition", rendered)
                assertTrue("Magnet playback must use a stable TextureView", originalTexture != null)
                // Keep this two-second fixture alive across the emulator's slow
                // configuration change so EndReached cannot masquerade as output loss.
                scenario.onActivity { originalPlayer!!.setPlaybackSpeed(0.05f) }
                var playerPosition = 0L
                scenario.onActivity { playerPosition = originalPlayer!!.currentPosition }
                scenario.onActivity { activity ->
                    PlayerActivity::class.java.getDeclaredMethod("changeFullscreen", Boolean::class.javaPrimitiveType)
                        .apply { isAccessible = true }.invoke(activity, true)
                }
                assertTrue("Entering fullscreen must keep rendering frames without a multi-second blackout",
                    waitForVideoFrame(scenario, timeoutMs = 4_000L))
                scenario.onActivity { activity ->
                    val fullscreenView = activity.findViewById<PlayerView>(com.omniplayer.magnet.R.id.video_surface)
                    assertTrue("Fullscreen must reuse the same PlayerView and video output", fullscreenView === originalView)
                    assertTrue("Fullscreen must keep the same active player", fullscreenView.player === originalPlayer)
                    assertTrue("Fullscreen must preserve playback intent", fullscreenView.player?.playWhenReady == true)
                    assertTrue("Fullscreen must not rewind playback", (fullscreenView.player?.currentPosition ?: 0L) >= playerPosition)
                    assertSame("Fullscreen must keep the same TextureView", originalTexture, fullscreenView.videoSurfaceView)
                    assertSame("Fullscreen must keep the TextureView in the same Android parent", originalTextureParent,
                        (fullscreenView.videoSurfaceView as TextureView).parent)
                    assertSame("Fullscreen must keep LibVLC's existing SurfaceTexture", originalSurfaceTexture,
                        (fullscreenView.videoSurfaceView as TextureView).surfaceTexture)
                    assertVideoAspectMatchesOutput(fullscreenView, originalPlayer!!)
                }
                scenario.onActivity { activity ->
                    PlayerActivity::class.java.getDeclaredMethod("changeFullscreen", Boolean::class.javaPrimitiveType)
                        .apply { isAccessible = true }.invoke(activity, false)
                }
                assertTrue("Leaving fullscreen must restore frames without a multi-second blackout",
                    waitForVideoFrame(scenario, timeoutMs = 4_000L))
                scenario.onActivity { activity ->
                    val embeddedView = activity.findViewById<PlayerView>(com.omniplayer.magnet.R.id.video_surface)
                    assertTrue("Embedded layout must restore the same PlayerView", embeddedView === originalView)
                    assertTrue("Exit fullscreen must keep the same active player", embeddedView.player === originalPlayer)
                    assertTrue("Exit fullscreen must preserve playback intent", embeddedView.player?.playWhenReady == true)
                    assertSame("Embedded playback must keep the same SurfaceTexture", originalSurfaceTexture,
                        (embeddedView.videoSurfaceView as TextureView).surfaceTexture)
                    assertSame("Returning inline must keep the TextureView in the same Android parent", originalTextureParent,
                        (embeddedView.videoSurfaceView as TextureView).parent)
                    assertVideoAspectMatchesOutput(embeddedView, originalPlayer!!)
                }
                scenario.onActivity { activity ->
                    PlayerActivity::class.java.getDeclaredMethod("changeFullscreen", Boolean::class.javaPrimitiveType)
                        .apply { isAccessible = true }.invoke(activity, true)
                }
                assertTrue("Repeated fullscreen changes must keep rendering video frames",
                    waitForVideoFrame(scenario, timeoutMs = 4_000L))
                scenario.onActivity { activity ->
                    val view = activity.findViewById<PlayerView>(com.omniplayer.magnet.R.id.video_surface)
                    assertTrue("Repeated fullscreen changes must keep the same PlayerView", view === originalView)
                    assertTrue("Repeated fullscreen changes must keep the same player", view.player === originalPlayer)
                }
            } finally {
                scenario.close()
                TorrentTasks.tasks.remove(id)
                folder.deleteRecursively()
            }
        }

    @Test fun torrentBlockTimeoutRetriesOnTheSamePlayerInstance() {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val id = UUID.randomUUID().toString().replace("-", "").padEnd(40, 'b').take(40)
            val source = "magnet:?xt=urn:btih:$id&so=0"
            val folder = File(context.cacheDir, "read-retry-player-$id").apply { mkdirs() }
            val mediaFile = File(folder, "fixture_h264.mp4")
            InstrumentationRegistry.getInstrumentation().context.assets.open("fixture_h264.mp4").use { input ->
                mediaFile.outputStream().use { input.copyTo(it) }
            }
            TorrentTasks.initialize(context)
            val file = TaskFile(0, mediaFile.name, mediaFile.length(), mediaFile.length())
            val task = TorrentTask(id, source, "Read retry fixture", folder, false).apply {
                files = listOf(file)
                selected = setOf(0)
                playingIndex = 0
                complete = true
                queued = false
            }
            TorrentTasks.tasks[id] = task
            var scenario: ActivityScenario<PlayerActivity>? = null
            try {
                val activeScenario = ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java)
                    .putExtra("source", source).putExtra("title", "Read retry fixture").putExtra("mode", "play"))
                scenario = activeScenario
                var originalView: PlayerView? = null
                var originalPlayer: Player? = null
                val firstFrameDeadline = System.currentTimeMillis() + 20_000L
                while (System.currentTimeMillis() < firstFrameDeadline && originalPlayer == null) {
                    activeScenario.onActivity { activity ->
                        originalView = activity.findViewById(com.omniplayer.magnet.R.id.video_surface)
                        originalPlayer = originalView?.player?.takeIf { it.videoSize.height > 0 }
                    }
                    if (originalPlayer == null) Thread.sleep(100L)
                }
                assertTrue("The local MP4 must render before simulating a read timeout", originalPlayer != null)
                activeScenario.onActivity { activity ->
                    PlayerActivity::class.java.getDeclaredMethod(
                        "retryStalledTorrentRead",
                        Player::class.java,
                        TorrentTask::class.java,
                        TorrentBlockWaitTimeoutException::class.java
                    ).apply { isAccessible = true }
                        .invoke(activity, originalPlayer, task, TorrentBlockWaitTimeoutException(12, 3))
                }
                activeScenario.onActivity { activity ->
                    val view = activity.findViewById<PlayerView>(com.omniplayer.magnet.R.id.video_surface)
                    assertTrue("A recoverable read timeout must not replace PlayerView", view === originalView)
                    assertTrue("A recoverable read timeout must keep the same player", view.player === originalPlayer)
                }
                val retryDeadline = System.currentTimeMillis() + 20_000L
                var recovered = false
                while (System.currentTimeMillis() < retryDeadline && !recovered) {
                    activeScenario.onActivity { activity ->
                        val view = activity.findViewById<PlayerView>(com.omniplayer.magnet.R.id.video_surface)
                        recovered = view === originalView && view.player === originalPlayer &&
                            view.player?.playWhenReady == true && view.player?.playbackState != Player.STATE_IDLE
                    }
                    if (!recovered) Thread.sleep(100L)
                }
                assertTrue("Retry must prepare the existing player without losing play state", recovered)
            } finally {
                scenario?.close()
                TorrentTasks.tasks.remove(id)
                folder.deleteRecursively()
            }
        }

    private fun controlsVisible(activity: PlayerActivity): Boolean =
        (PlayerActivity::class.java.declaredFields
            .first { it.name.startsWith("controlsVisible") }
            .apply { isAccessible = true }.get(activity) as androidx.compose.runtime.MutableState<*>).value == true

    private fun Bitmap?.hasVisibleVideoPixels(): Boolean {
        if (this == null) return false
        val colors = HashSet<Int>()
        var litPixels = 0
        for (y in 0 until height step 3) for (x in 0 until width step 3) {
            val color = getPixel(x, y) and 0x00FFFFFF
            if (color != 0) litPixels++
            colors += color
        }
        return litPixels >= 8 && colors.size >= 4
    }

    private fun waitForVideoFrame(
        scenario: ActivityScenario<PlayerActivity>,
        timeoutMs: Long = 15_000L,
        onReady: (PlayerView, Player) -> Unit = { _, _ -> }
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        var rendered = false
        while (System.currentTimeMillis() < deadline && !rendered) {
            var readyView: PlayerView? = null
            var readyPlayer: Player? = null
            var textureView: TextureView? = null
            scenario.onActivity { activity ->
                val view = activity.findViewById<PlayerView>(com.omniplayer.magnet.R.id.video_surface)
                val player = view?.player
                if (view != null && player != null) {
                    readyView = view
                    readyPlayer = player
                    textureView = view.videoSurfaceView as? TextureView
                }
            }
            val bitmap = textureView?.takeIf { it.isAvailable && it.width > 0 && it.height > 0 }?.getBitmap(48, 27)
            if (readyView != null && readyPlayer != null && bitmap.hasVisibleVideoPixels()) {
                onReady(readyView!!, readyPlayer!!)
                rendered = true
            }
            bitmap?.recycle()
            if (!rendered) Thread.sleep(100L)
        }
        return rendered
    }

    private fun assertVideoAspectMatchesOutput(view: PlayerView, player: Player) {
        val output = view.videoSurfaceView as TextureView
        val video = player.videoSize
        val expectedRatio = video.width * video.pixelWidthHeightRatio / video.height.toFloat()
        val outputRatio = output.width.toFloat() / output.height.coerceAtLeast(1)
        assertTrue("Visible frame ratio $expectedRatio must fit TextureView ratio $outputRatio",
            expectedRatio > 0f && kotlin.math.abs(expectedRatio - outputRatio) <= expectedRatio * 0.08f)
    }
}
