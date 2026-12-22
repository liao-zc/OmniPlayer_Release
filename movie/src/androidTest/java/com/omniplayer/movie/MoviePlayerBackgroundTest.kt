package com.omniplayer.movie

import android.content.Intent
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MoviePlayerBackgroundTest {
    @Test fun playbackPausesInBackgroundAndStaysPausedWhenAppReturns() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val mediaFile = File(context.cacheDir, "movie-background-fixture.mp4")
        instrumentation.context.assets.open("fixture_h264.mp4").use { input ->
            mediaFile.outputStream().use { input.copyTo(it) }
        }
        val intent = Intent(context, MoviePlayerActivity::class.java)
            .putExtra(MoviePlayerActivity.EXTRA_URL, mediaFile.absolutePath)
            .putExtra(MoviePlayerActivity.EXTRA_TITLE, "Background playback fixture")
            .putExtra(MoviePlayerActivity.EXTRA_LOCAL, true)
        val scenario = ActivityScenario.launch<MoviePlayerActivity>(intent)
        try {
            var playing = false
            val playerField = MoviePlayerActivity::class.java.getDeclaredField("player").apply { isAccessible = true }
            val deadline = SystemClock.elapsedRealtime() + 15_000L
            while (!playing && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity { activity ->
                    val player = playerField.get(activity) as? ExoPlayer
                    if (player?.isPlaying == true) {
                        player.setPlaybackSpeed(0.25f)
                        playing = true
                    }
                }
                if (!playing) Thread.sleep(50L)
            }
            assertTrue("Local fixture must start playing before backgrounding", playing)

            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            scenario.onActivity { activity ->
                val player = playerField.get(activity) as ExoPlayer
                assertFalse("Playback intent must stop when the Activity leaves foreground", player.playWhenReady)
            }

            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                val player = playerField.get(activity) as ExoPlayer
                assertFalse("Returning to the app must not restart playback automatically", player.playWhenReady)
            }
        } finally {
            scenario.close()
            mediaFile.delete()
        }
    }
}
