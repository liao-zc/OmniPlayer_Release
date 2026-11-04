package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import android.content.Intent
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.player.FullscreenControlsPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullscreenPlaybackControlsTest {
    @Test fun fullscreenControlsHideOnlyAfterTheConfiguredIdleDelay() {
        assertEquals(5_000L, FullscreenControlsPolicy.AUTO_HIDE_DELAY_MS)
        assertTrue(FullscreenControlsPolicy.shouldAutoHide(fullscreen = true, floating = false))
        assertFalse(FullscreenControlsPolicy.shouldAutoHide(fullscreen = false, floating = false))
        assertFalse(FullscreenControlsPolicy.shouldAutoHide(fullscreen = true, floating = true))
    }

    @Test fun invalidPlaybackCanExitAndHomeCanOpenAgain() {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        val player = ActivityScenario.launch<PlayerActivity>(Intent(app, PlayerActivity::class.java).putExtra("source", "invalid"))
        player.onActivity { activity ->
            assertFalse(activity.isFinishing)
            activity.finish()
        }
        player.close()
        val home = ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java))
        home.onActivity { activity -> assertTrue(activity.window.decorView.isShown) }
        home.close()
    }
}
