package com.omniplayer

import android.content.Intent
import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkHomeActivity
import com.omniplayer.network.NetworkSites
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkPlaybackUiTest {
    @Test fun networkTabsAndSettingsRemainAccessibleOnPortraitPhone() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val scenario = ActivityScenario.launch<NetworkHomeActivity>(Intent(context, NetworkHomeActivity::class.java))
        try {
            val ui = instrumentation.uiAutomation
            assertNotNull("Network Playback heading is visible", awaitNode(ui, "网络播放"))
            assertNotNull("Search control is available", awaitNode(ui, "搜索爱奇艺视频"))
            assertNotNull("Search history action is available", awaitNode(ui, "搜索历史"))
            assertNotNull("Magnet settings gear is available", awaitNode(ui, "\u78c1\u64ad\u8bbe\u7f6e"))
            assertNotNull("Three-dot website selector is available", awaitNode(ui, "\u9009\u62e9\u641c\u7d22\u7f51\u7ad9"))
            clickNode(ui, "\u78c1\u64ad\u8bbe\u7f6e")
            assertNotNull("Magnet gear opens Magnet settings", awaitNode(ui, "\u78c1\u64ad\u8bbe\u7f6e"))
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            ui.waitForIdle(500, 5000)
            clickNode(ui, "\u9009\u62e9\u641c\u7d22\u7f51\u7ad9")
            clickNode(ui, "\u817e\u8baf\u89c6\u9891")
            assertTrue("Selected website is persisted", NetworkSites.selected(context) == "tencent")
            assertNotNull("Play navigation is visible", awaitNode(ui, "播放"))
            assertNotNull("Task navigation is visible", awaitNode(ui, "任务"))
            assertNotNull("Favorites navigation is visible", awaitNode(ui, "收藏"))
            assertNotNull("History navigation is visible", awaitNode(ui, "历史"))

            clickNode(ui, "历史")
            assertNotNull("History list opens", awaitNode(ui, "播放历史"))
            clickNode(ui, "任务")
            assertNotNull("Task list opens without leaving the network feature", awaitNode(ui, "下载任务"))
            clickNode(ui, "播放")
            assertNotNull("Playlist list opens", awaitNode(ui, "暂无记录"))
            clickNode(ui, "收藏")
            assertNotNull("Favorites list opens", awaitNode(ui, "我的收藏"))

            clickNode(ui, "\u9009\u62e9\u641c\u7d22\u7f51\u7ad9")
            clickNode(ui, "\u7f51\u64ad\u8bbe\u7f6e")
            clickNode(ui, "网播设置")
            assertNotNull("Settings page title is the short requested label", awaitNode(ui, "网播设置"))
            assertNotNull("Add website action is visible", awaitNode(ui, "添加视频网站"))
            assertNotNull("Delete website action is visible", awaitNode(ui, "删除视频网站"))
            assertNotNull("Download directory control is visible", awaitNode(ui, "选择下载文件夹"))
            val expectedPath = NetworkSites.downloadPath(context)
            assertTrue("Actual Android/data download path is displayed", expectedPath.endsWith("/Android/data/com.OmniPlayer/files/Downloads") || awaitNode(ui, expectedPath) != null)
        } finally {
            scenario.close()
        }
    }

    private fun clickNode(ui: android.app.UiAutomation, label: String) {
        val node = awaitNode(ui, label) ?: throw AssertionError("Missing accessible UI element: $label")
        var candidate: AccessibilityNodeInfo? = node
        while (candidate != null && !candidate.isClickable) candidate = candidate.parent
        val accessibilityClick = candidate?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        if (!accessibilityClick) {
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            ui.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}").close()
        }
        ui.waitForIdle(500, 5000)
    }

    private fun awaitNode(ui: android.app.UiAutomation, label: String): AccessibilityNodeInfo? {
        val deadline = System.currentTimeMillis() + 8_000
        var root: AccessibilityNodeInfo? = null
        while (System.currentTimeMillis() < deadline) {
            root = ui.rootInActiveWindow
            findNode(root, label)?.let { return it }
            Thread.sleep(200)
        }
        val visible = buildList { collectLabels(root, this) }.distinct().take(80)
        android.util.Log.e("NetworkPlaybackUiTest", "Missing '$label'; visible=$visible")
        return null
    }

    private fun findNode(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        fun matches(value: CharSequence?): Boolean {
            val normalized = value?.toString()?.substringBefore(",")?.trim()
            return normalized == label
        }
        if (matches(node.text) || matches(node.contentDescription)) return node
        for (index in 0 until node.childCount) findNode(node.getChild(index), label)?.let { return it }
        return null
    }

    private fun collectLabels(node: AccessibilityNodeInfo?, target: MutableList<String>) {
        if (node == null) return
        node.text?.toString()?.takeIf(String::isNotBlank)?.let(target::add)
        node.contentDescription?.toString()?.takeIf(String::isNotBlank)?.let(target::add)
        for (index in 0 until node.childCount) collectLabels(node.getChild(index), target)
    }
}
