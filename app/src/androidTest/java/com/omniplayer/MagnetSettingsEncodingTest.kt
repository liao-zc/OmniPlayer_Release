package com.omniplayer

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.SearchEngineSettingsActivity
import com.omniplayer.settings.SettingsActivity
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MagnetSettingsEncodingTest {
    @Test fun magnetSettingsScreenShowsReadableChineseLabels() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, SettingsActivity::class.java).putExtra("section", "magnet")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SettingsActivity>(intent)
        try {
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            listOf(
                "磁播设置",
                "存储位置",
                "下载目录（绝对路径）",
                "选择下载文件夹",
                "最大任务数",
                "最大同时下载数量（1–20）",
                "默认搜索引擎",
                "保存磁播设置"
            ).forEach { label ->
                assertNotNull("Magnet settings label is missing or garbled: $label", awaitNode(ui, label))
            }
        } finally {
            scenario.close()
        }
    }

    @Test fun searchEngineEditorShowsReadableChineseLabels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val scenario = androidx.test.core.app.ActivityScenario.launch<SearchEngineSettingsActivity>(Intent(context, SearchEngineSettingsActivity::class.java))
        try {
            val ui = instrumentation.uiAutomation
            assertNotNull("Search engine settings title must be readable", awaitNode(ui, "搜索引擎管理"))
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
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            ui.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}").close()
        }
        ui.waitForIdle(250, 3000)
    }

    private fun awaitNode(ui: android.app.UiAutomation, label: String): AccessibilityNodeInfo? = awaitNodeMatching(ui) { it == label }
    private fun awaitNodeContaining(ui: android.app.UiAutomation, label: String): AccessibilityNodeInfo? = awaitNodeMatching(ui) { it.contains(label) }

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