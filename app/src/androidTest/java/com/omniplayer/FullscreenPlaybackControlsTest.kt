package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import android.content.Intent
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.core.media.PlaybackControlsPolicy
import com.omniplayer.core.media.PlayerControlsLayoutPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullscreenPlaybackControlsTest {
    @Test fun embeddedControlBarAdaptsToAvailableWidthWithoutClippingItsActions() {
        assertEquals(180.dp, PlayerControlsLayoutPolicy.embeddedHeight(360.dp))
        assertEquals(92.dp, PlayerControlsLayoutPolicy.embeddedHeight(720.dp))
    }

    @Test fun connectedPeerCountIsVisibleOnlyWhileADownloadIsRunning() {
        assertTrue(PlayerControlsLayoutPolicy.showConnectedPeers(download = true, paused = false, queued = false, complete = false, cancelled = false))
        assertFalse(PlayerControlsLayoutPolicy.showConnectedPeers(download = true, paused = true, queued = false, complete = false, cancelled = false))
        assertFalse(PlayerControlsLayoutPolicy.showConnectedPeers(download = true, paused = false, queued = false, complete = true, cancelled = false))
        assertFalse(PlayerControlsLayoutPolicy.showConnectedPeers(download = true, paused = false, queued = false, complete = false, cancelled = true))
    }

    @Test fun fullscreenControlsHideOnlyAfterTheConfiguredIdleDelay() {
        assertEquals(5_000L, PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS)
        assertTrue(PlaybackControlsPolicy.shouldAutoHideFullscreen(fullscreen = true, floating = false))
        assertFalse(PlaybackControlsPolicy.shouldAutoHideFullscreen(fullscreen = false, floating = false))
        assertFalse(PlaybackControlsPolicy.shouldAutoHideFullscreen(fullscreen = true, floating = true))
    }

    @Test fun invalidPlaybackCanExitAndHomeCanOpenAgain() {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        android.util.Log.i("FullscreenLifecycleTest", "launch-player")
        val player = ActivityScenario.launch<PlayerActivity>(Intent(app, PlayerActivity::class.java).putExtra("source", "invalid"))
        player.onActivity { activity ->
            assertFalse(activity.isFinishing)
            activity.finish()
        }
        android.util.Log.i("FullscreenLifecycleTest", "close-player")
        player.close()
        android.util.Log.i("FullscreenLifecycleTest", "launch-home")
        val home = ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java))
        android.util.Log.i("FullscreenLifecycleTest", "verify-home")
        home.onActivity { activity -> assertTrue(activity.window.decorView.isShown) }
        android.util.Log.i("FullscreenLifecycleTest", "close-home")
        home.close()
        android.util.Log.i("FullscreenLifecycleTest", "finished")
    }
}
