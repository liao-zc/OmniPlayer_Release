package com.omniplayer

import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.PlayerActivity
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullscreenPlaybackControlsTest {
    @Test fun invalidPlaybackCanExitAndHomeCanOpenAgain() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.executeShellCommand("pm grant com.OmniPlayer android.permission.POST_NOTIFICATIONS").close()
        }
        val home = ActivityScenario.launch(MainActivity::class.java)
        val playerMonitor = instrumentation.addMonitor(PlayerActivity::class.java.name, null, false)
        try {
            home.onActivity { activity ->
                activity.startActivity(Intent(activity, PlayerActivity::class.java).putExtra("source", "invalid"))
            }
            val player = instrumentation.waitForMonitorWithTimeout(playerMonitor, 5_000) as? PlayerActivity
                ?: throw AssertionError("The App did not open its Magnet player")
            instrumentation.runOnMainSync {
                if (!player.isFinishing && !player.isDestroyed) player.finish()
            }
            instrumentation.waitForIdleSync()
            home.onActivity { activity ->
                assertTrue("Home returns to the foreground after invalid playback exits", activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                assertTrue(activity.window.decorView.isShown)
            }
        } finally {
            instrumentation.removeMonitor(playerMonitor)
            val remainingPlayer = AtomicReference<PlayerActivity?>()
            instrumentation.runOnMainSync {
                remainingPlayer.set(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<PlayerActivity>().firstOrNull())
                remainingPlayer.get()?.finish()
            }
            home.close()
        }

        val relaunched = ActivityScenario.launch(MainActivity::class.java)
        try {
            relaunched.onActivity { activity ->
                assertTrue("The App home can be opened again after leaving the player", activity.window.decorView.isShown)
            }
        } finally {
            relaunched.close()
        }
    }
}
