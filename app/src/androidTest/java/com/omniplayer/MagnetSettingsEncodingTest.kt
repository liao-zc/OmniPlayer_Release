package com.omniplayer

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.SettingsStore
import com.omniplayer.settings.SettingsActivity
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MagnetSettingsEncodingTest {
    @Test fun searchEngineSettingsShowsOneTapRefreshAction() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val scenario = androidx.test.core.app.ActivityScenario.launch<com.omniplayer.magnet.SearchEngineSettingsActivity>(Intent(context, com.omniplayer.magnet.SearchEngineSettingsActivity::class.java))
        try {
            assertNotNull("Search engine manager must expose the one-tap refresh action", awaitNode(instrumentation.uiAutomation, "\u5237\u65b0\u6240\u6709\u641c\u7d22\u5f15\u64ce"))
        } finally {
            scenario.close()
        }
    }

    @Test fun magnetSettingsScreenUsesSharedCardAndFolderLayout() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, SettingsActivity::class.java).putExtra("section", "magnet")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SettingsActivity>(intent)
        try {
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            listOf(
                "\u78c1\u64ad\u8bbe\u7f6e",
                "\u641c\u7d22\u5f15\u64ce",
            ).forEach { label ->
                assertNotNull("Magnet settings label is missing: $label", awaitNode(ui, label))
            }
            assertNotNull(
                "The task limit remains reachable by scrolling on smaller screens",
                scrollTo(ui, "\u6700\u5927\u4efb\u52a1\u6570\uff081\u201320\uff09")
            )
            val taskLimitField = scrollTo(ui, "\u6700\u5927\u5e76\u53d1\u4e0b\u8f7d\u6570")
                ?: throw AssertionError("The task limit input is missing or clipped")
            val fieldBounds = android.graphics.Rect().also(taskLimitField::getBoundsInScreen)
            val minimumFieldHeight = (56 * context.resources.displayMetrics.density).toInt()
            assertTrue(
                "The task limit input must meet the 56dp touch and text height; got ${fieldBounds.height()}px",
                fieldBounds.height() >= minimumFieldHeight
            )
            val configuredLimit = SettingsStore.prefs(context).getInt("max-downloads", 5).toString()
            assertNotNull(
                "The configured task limit remains visible and readable",
                findNode(ui.rootInActiveWindow) { it == configuredLimit }
            )
            assertNotNull(
                "The download location remains reachable by scrolling",
                scrollTo(ui, "\u4e0b\u8f7d\u4f4d\u7f6e")
            )
            assertNull("Settings are saved as values change; no save card remains", awaitNode(ui, "\u4fdd\u5b58\u78c1\u64ad\u8bbe\u7f6e"))
            assertNotNull("The engine list has a visible add action", awaitNodeContaining(ui, "\u6dfb\u52a0\u641c\u7d22\u5f15\u64ce"))
            val expectedPath = java.io.File(context.getExternalFilesDir(null), "Downloads/magnet").absolutePath
            assertNotNull(
                "Magnet downloads use the app-scoped magnet folder",
                scrollTo(ui, expectedPath)
            )
            assertNotNull(
                "The download-folder action is reachable on smaller screens by scrolling",
                scrollTo(ui, "\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939")
            )
            assertNull("The separate default-engine control is removed", findNode(ui.rootInActiveWindow) { it == "\u9ed8\u8ba4\u641c\u7d22\u5f15\u64ce" })
        } finally {
            scenario.close()
        }
    }

    @Test fun searchEngineEditorShowsReadableChineseLabels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val scenario = androidx.test.core.app.ActivityScenario.launch<com.omniplayer.magnet.SearchEngineSettingsActivity>(Intent(context, com.omniplayer.magnet.SearchEngineSettingsActivity::class.java))
        try {
            val ui = instrumentation.uiAutomation
            assertNotNull("Search engine settings title must be readable", awaitNode(ui, "\u641c\u7d22\u5f15\u64ce"))
            val addButton = awaitNodeContaining(ui, "\u6dfb\u52a0\u641c\u7d22\u5f15\u64ce")
                ?: throw AssertionError("Missing readable add-engine button")
            click(ui, addButton)
            assertNotNull("Editor title must be readable", awaitNode(ui, "\u6dfb\u52a0\u641c\u7d22\u5f15\u64ce"))
            assertNotNull("Name field label must be readable", awaitNode(ui, "\u540d\u79f0"))
            assertNotNull("Website field label must be readable", awaitNode(ui, "\u7f51\u7ad9\u5730\u5740"))
            assertNotNull("Search template field label must be readable", awaitNode(ui, "\u641c\u7d22\u5730\u5740\u6a21\u677f\uff08\u53ef\u9009\uff0c%s \u4ee3\u8868\u5173\u952e\u8bcd\uff09"))
            assertNotNull("Save action must be readable", awaitNode(ui, "\u4fdd\u5b58"))
            assertNotNull("Cancel action must be readable", awaitNode(ui, "\u53d6\u6d88"))
        } finally {
            scenario.close()
        }
    }

    private fun click(ui: android.app.UiAutomation, node: AccessibilityNodeInfo) {
        var candidate: AccessibilityNodeInfo? = node
        while (candidate != null && !candidate.isClickable) candidate = candidate.parent
        if (candidate?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            ui.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}").close()
        }
        ui.waitForIdle(250, 3000)
    }

    private fun awaitNode(ui: android.app.UiAutomation, label: String): AccessibilityNodeInfo? = awaitNodeMatching(ui) { it == label }
    private fun awaitNodeContaining(ui: android.app.UiAutomation, label: String): AccessibilityNodeInfo? = awaitNodeMatching(ui) { it.contains(label) }

    private fun scrollTo(ui: android.app.UiAutomation, label: String): AccessibilityNodeInfo? {
        repeat(5) {
            findNode(ui.rootInActiveWindow) { it == label }?.let { return it }
            val bounds = android.graphics.Rect()
            ui.rootInActiveWindow?.getBoundsInScreen(bounds)
            if (bounds.height() <= 0) return null
            val x = bounds.centerX()
            ui.executeShellCommand("input swipe $x ${bounds.bottom - bounds.height() / 6} $x ${bounds.top + bounds.height() / 4} 300").close()
            ui.waitForIdle(150, 2000)
        }
        return findNode(ui.rootInActiveWindow) { it == label }
    }

    private fun awaitNodeMatching(ui: android.app.UiAutomation, matches: (String) -> Boolean): AccessibilityNodeInfo? {
        val deadline = System.currentTimeMillis() + 90_000
        do {
            findNode(ui.rootInActiveWindow, matches)?.let { return it }
            ui.waitForIdle(100, 1000)
        } while (System.currentTimeMillis() < deadline)
        return null
    }

    private fun findNode(node: AccessibilityNodeInfo?, matches: (String) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString()?.let(matches) == true || node.contentDescription?.toString()?.let(matches) == true) return node
        for (index in 0 until node.childCount) findNode(node.getChild(index), matches)?.let { return it }
        return null
    }
}
