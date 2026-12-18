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
import com.omniplayer.core.DisplaySettings
import com.omniplayer.core.SettingsStore
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsVisualConsistencyTest {
    @Test
    fun networkSettingsBackgroundFollowsAppBackgroundChoice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = SettingsStore.prefs(context)
        val oldChoice = preferences.getString("background-preset", null)
        val selectedChoice = DisplaySettings.backgroundChoices.entries.last()
        preferences.edit().putString("background-preset", selectedChoice.key).commit()
        val expectedColor = DisplaySettings.background(context).toArgb()
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val scenario = ActivityScenario.launch(NetworkSettingsActivity::class.java)
        try {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            Thread.sleep(300L)
            val screenshot = ui.takeScreenshot()
            assertEquals("Network settings canvas should use the selected app background", expectedColor, screenshot.getPixel(2, screenshot.height / 2))
        } finally {
            scenario.close()
            preferences.edit().apply {
                if (oldChoice == null) remove("background-preset") else putString("background-preset", oldChoice)
            }.commit()
        }
    }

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
