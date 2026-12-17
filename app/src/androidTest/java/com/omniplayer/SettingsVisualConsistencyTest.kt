package com.omniplayer

import android.app.UiAutomation
import android.content.Intent
import android.graphics.Rect
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.live.IptvSettingsActivity
import com.omniplayer.movie.MovieSettingsActivity
import com.omniplayer.network.NetworkSettingsActivity
import com.omniplayer.settings.SettingsActivity
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsVisualConsistencyTest {
    @Test
    fun settingsScreensUseSharedHeaderGeometry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val titleBounds = listOf(
            headerBounds(ui) { ActivityScenario.launch(IptvSettingsActivity::class.java) },
            headerBounds(ui) { ActivityScenario.launch(MovieSettingsActivity::class.java) },
            headerBounds(ui) { ActivityScenario.launch(NetworkSettingsActivity::class.java) },
            headerBounds(ui) {
                ActivityScenario.launch<SettingsActivity>(
                    Intent(context, SettingsActivity::class.java).putExtra("section", "general")
                )
            }
        )

        assertTrue("Settings headers should share a common text height", titleBounds.map { it.height() }.distinct().size == 1)
        assertTrue("Settings headers should align to the same top inset", titleBounds.map { it.top }.distinct().size == 1)
    }

    private fun headerBounds(ui: UiAutomation, launch: () -> ActivityScenario<*>): Rect {
        val scenario = launch()
        try {
            val title = awaitSettingsTitle(ui)
            assertNotNull("Settings title was not rendered", title)
            return Rect().also { title!!.getBoundsInScreen(it) }
        } finally {
            scenario.close()
        }
    }

    private fun awaitSettingsTitle(ui: UiAutomation): android.view.accessibility.AccessibilityNodeInfo? {
        val deadline = System.currentTimeMillis() + 8_000L
        while (System.currentTimeMillis() < deadline) {
            findSettingsTitle(ui.rootInActiveWindow)?.let { return it }
            Thread.sleep(100L)
        }
        return null
    }

    private fun findSettingsTitle(root: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.text?.toString() in setOf("直播设置", "影播设置", "网播设置", "通用设置")) return root
        for (index in 0 until root.childCount) findSettingsTitle(root.getChild(index))?.let { return it }
        return null
    }
}
