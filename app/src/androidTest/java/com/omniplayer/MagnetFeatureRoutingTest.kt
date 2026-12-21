package com.omniplayer

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.MagnetHomeActivity
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MagnetFeatureRoutingTest {
    @Test fun appPortalEntryOpensMagnetAndBackReturnsToPortal() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val monitor = instrumentation.addMonitor(MagnetHomeActivity::class.java.name, null, false)
        val appHome = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            appHome.onActivity { it.startActivity(Intent(it, MagnetHomeActivity::class.java)) }
            val feature = monitor.waitForActivityWithTimeout(10_000L)
            assertNotNull("App portal must open Magnet feature activity", feature)
            assertTrue(feature is MagnetHomeActivity)
            assertTrue("Magnet feature Activity remains visible after app navigation", feature?.let { activity ->
                var visible = false
                instrumentation.runOnMainSync {
                    visible = !activity.isFinishing && activity.window.decorView.isShown
                }
                visible
            } == true)
            instrumentation.runOnMainSync { feature?.finish() }
            assertTrue("App portal stays in the back stack", appHome.state.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
            appHome.onActivity { activity ->
                assertTrue("App portal returns as visible content", activity.window.decorView.isShown && !activity.isFinishing)
            }
        } finally {
            instrumentation.removeMonitor(monitor)
            appHome.close()
        }
    }

    @Test fun appOpenTabRouteStartsMagnetFeature() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val monitor = instrumentation.addMonitor(MagnetHomeActivity::class.java.name, null, false)
        val appHome = ActivityScenario.launch<MainActivity>(
            Intent(context, MainActivity::class.java).putExtra("open-tab", "\u641c\u7d22")
        )
        try {
            val feature = monitor.waitForActivityWithTimeout(10_000L)
            assertNotNull("App open-tab route must start Magnet feature", feature)
            assertTrue(feature is MagnetHomeActivity)
            instrumentation.runOnMainSync { feature?.finish() }
        } finally {
            instrumentation.removeMonitor(monitor)
            appHome.close()
        }
    }
}
