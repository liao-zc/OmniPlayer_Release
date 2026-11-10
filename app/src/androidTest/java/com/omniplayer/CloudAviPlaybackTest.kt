package com.omniplayer

import com.omniplayer.magnet.model.*

import android.content.Intent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import com.omniplayer.magnet.VlcTorrentPlayer
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Replays the short lived cloud-downloaded AVI using the production LibVLC surface/player path. */
@RunWith(AndroidJUnit4::class)
class CloudAviPlaybackTest {
    @Test fun suppliedCloudAviRendersAndAdvancesLocally() {
        val args = InstrumentationRegistry.getArguments()
        val mediaPath = args.getString("diagnosticAviPath").orEmpty()
        assumeTrue("Pass diagnosticAviPath to opt into the downloaded AVI check", mediaPath.isNotBlank())

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val mediaFile = File(mediaPath)
        assertTrue("Cloud AVI is missing at $mediaPath", mediaFile.isFile && mediaFile.length() > 0L)

        val row = TaskFile(0, mediaFile.name, mediaFile.length(), mediaFile.length())
        val task = TorrentTask("b".repeat(40), "magnet:?xt=urn:btih:${"b".repeat(40)}", "Cloud AVI verification", mediaFile.parentFile!!, false).apply {
            files = listOf(row)
            selected = setOf(0)
            complete = true
        }
        val frame = CountDownLatch(1)
        val error = AtomicReference<String?>()
        val playerRef = AtomicReference<VlcTorrentPlayer?>()
        val viewRef = AtomicReference<PlayerView?>()
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                val player = VlcTorrentPlayer(activity, task, row, readVerifiedLocalFile = true)
                player.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { frame.countDown() }
                    override fun onPlayerError(playbackError: androidx.media3.common.PlaybackException) {
                        error.set(playbackError.message)
                        frame.countDown()
                    }
                })
                val view = PlayerView(activity).apply { useController = false; this.player = player }
                activity.findViewById<ViewGroup>(android.R.id.content)
                    .addView(view, FrameLayout.LayoutParams(640, 480))
                playerRef.set(player)
                viewRef.set(view)
                player.prepare()
                player.play()
            }
            assertTrue("AVI produced neither a video frame nor a decoder response", frame.await(25, TimeUnit.SECONDS))
            assertTrue("Downloaded AVI did not render video: ${error.get()}", error.get() == null)
            scenario.onActivity {
                val player = playerRef.get()!!
                assertTrue("AVI video dimensions were not reported: ${player.videoSize}", player.videoSize.height > 0)
                assertTrue("AVI duration was not reported: ${player.duration}", player.duration > 0L)
            }
            val initialPosition = playerRef.get()!!.currentPosition
            Thread.sleep(5_000L)
            assertTrue("AVI playback position did not advance", playerRef.get()!!.currentPosition >= initialPosition + 3_000L)
        } finally {
            scenario.onActivity { viewRef.getAndSet(null)?.player = null; playerRef.getAndSet(null)?.release() }
            scenario.close()
        }
    }
}
