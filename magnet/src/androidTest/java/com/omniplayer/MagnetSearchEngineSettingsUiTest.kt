package com.omniplayer

import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.SearchEngineSettingsActivity
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MagnetSearchEngineSettingsUiTest {
    @Test fun managerShowsOneTapRefreshAction() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val scenario = ActivityScenario.launch<SearchEngineSettingsActivity>(Intent(context, SearchEngineSettingsActivity::class.java))
        try {
            assertNotNull("Search engine manager must expose the one-tap refresh action", awaitNode(instrumentation.uiAutomation, "刷新所有搜索引擎"))
        } finally {
            scenario.close()
        }
    }

    @Test fun editorShowsReadableChineseLabels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val scenario = ActivityScenario.launch<SearchEngineSettingsActivity>(Intent(context, SearchEngineSettingsActivity::class.java))
        try {
            val ui = instrumentation.uiAutomation
            assertNotNull("Search engine settings title must be readable", awaitNode(ui, "搜索引擎"))
            val addButton = awaitNodeContaining(ui, "添加搜索引擎")
                ?: throw AssertionError("Missing readable add-engine button")
            click(ui, addButton)
            assertNotNull("Editor title must be readable", awaitNode(ui, "添加搜索引擎"))
            assertNotNull("Name field label must be readable", awaitNode(ui, "名称"))
            assertNotNull("Website field label must be readable", awaitNode(ui, "网站地址"))
            assertNotNull("Search template field label must be readable", awaitNode(ui, "搜索地址模板（可选，%s 代表关键词）"))
            assertNotNull("Save action must be readable", awaitNode(ui, "保存"))
            assertNotNull("Cancel action must be readable", awaitNode(ui, "取消"))
        } finally {
            scenario.close()
        }
    }

    private fun click(ui: android.app.UiAutomation, node: AccessibilityNodeInfo) {
        var candidate: AccessibilityNodeInfo? = node
        while (candidate != null && !candidate.isClickable) candidate = candidate.parent
        if (candidate?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            ui.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}").close()
        }
        ui.waitForIdle(250, 3_000)
    }

    private fun awaitNode(ui: android.app.UiAutomation, label: String): AccessibilityNodeInfo? = awaitNodeMatching(ui) { it == label }
    private fun awaitNodeContaining(ui: android.app.UiAutomation, label: String): AccessibilityNodeInfo? = awaitNodeMatching(ui) { it.contains(label) }

    private fun awaitNodeMatching(ui: android.app.UiAutomation, matches: (String) -> Boolean): AccessibilityNodeInfo? {
        val deadline = System.currentTimeMillis() + 90_000
        var lastRoot = "<no active window>"
        do {
            var root = ui.rootInActiveWindow
            val packageName = root?.packageName?.toString().orEmpty()
            val olderTargetWarning = findNode(root) { it.contains("older version of Android", ignoreCase = true) }
            if (packageName == "android" && olderTargetWarning != null) {
                findNode(root) { it.equals("OK", ignoreCase = true) }?.let { click(ui, it) }
                root = ui.rootInActiveWindow
            }
            if (packageName.contains("permissioncontroller") || packageName.contains("packageinstaller")) {
                val platformContinue = findNode(root) {
                    it.equals("OK", ignoreCase = true) || it.equals("Continue", ignoreCase = true) || it.equals("继续", ignoreCase = true)
                }
                if (platformContinue != null) {
                    click(ui, platformContinue)
                    root = ui.rootInActiveWindow
                }
            }
            lastRoot = describe(root)
            findNode(root, matches)?.let { return it }
            ui.waitForIdle(100, 1_000)
        } while (System.currentTimeMillis() < deadline)
        android.util.Log.e("MagnetSearchEngineSettingsUiTest", "Timed out. Last accessibility root: $lastRoot")
        return null
    }

    private fun describe(root: AccessibilityNodeInfo?): String {
        if (root == null) return "<no active window>"
        val values = mutableListOf<String>()
        fun append(node: AccessibilityNodeInfo?) {
            if (node == null) return
            node.text?.toString()?.let(values::add)
            node.contentDescription?.toString()?.let(values::add)
            for (index in 0 until node.childCount) append(node.getChild(index))
        }
        append(root)
        return "package=${root.packageName}, labels=${values.distinct().take(40)}"
    }

    private fun findNode(node: AccessibilityNodeInfo?, matches: (String) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString()?.let(matches) == true || node.contentDescription?.toString()?.let(matches) == true) return node
        for (index in 0 until node.childCount) findNode(node.getChild(index), matches)?.let { return it }
        return null
    }
}
