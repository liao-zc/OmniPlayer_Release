package com.omniplayer

import android.content.Intent
import android.accessibilityservice.AccessibilityService
import android.view.View
import android.view.ViewGroup
import android.view.TextureView
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkHomeActivity
import com.omniplayer.network.NetworkSites
import com.omniplayer.network.NetworkPlayerActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkPlaybackUiTest {
    @Test fun networkPlayerUsesTheInAppTextureSurfaceForVideoRotation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, "https://media.example/rotation-check.mp4")
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, "Rotation check")
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "bilibili")
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        try {
            scenario.onActivity { activity ->
                val playerView = findPlayerView(activity.window.decorView)
                assertNotNull("Episode playback opens the app's native PlayerView", playerView)
                assertTrue("TextureView applies encoded video rotation metadata", playerView!!.videoSurfaceView is TextureView)
                assertEquals("Bilibili inverted frames are corrected inside the in-app player", 180f, playerView.videoSurfaceView?.rotation ?: 0f, 0f)
                val statusBarId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
                if (statusBarId != 0) {
                    val statusBarHeight = activity.resources.getDimensionPixelSize(statusBarId)
                    val playerLocation = IntArray(2)
                    playerView.getLocationOnScreen(playerLocation)
                    assertTrue("Video starts below the status bar inset", playerLocation[1] >= statusBarHeight)
                }
                assertTrue("Player activity remains in the app", !activity.isFinishing)
            }
        } finally {
            scenario.close()
        }
    }

    @Test fun networkPlayerKeepsEveryControlVisibleOnOneRow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, "https://media.example/controls-check.mp4")
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, "Controls check")
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        try {
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            val labels = listOf(
                "上一集", "快退", "暂停/继续", "快进", "下一集", "画质选择",
                "音轨和字幕选择", "倍速 1.00×", "剧集列表", "收藏", "全屏"
            )
            val centers = labels.map { label ->
                val node = awaitNode(ui, label) ?: throw AssertionError("Missing player control: $label")
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                assertTrue("Player control has a visible touch area: $label", bounds.width() > 0 && bounds.height() > 0)
                bounds.centerY()
            }
            assertTrue("All player actions share a single control row", centers.maxOrNull()!! - centers.minOrNull()!! <= 4)
            assertNotNull("Current speed is shown as text beside a dropdown arrow", awaitNode(ui, "1.0×"))
            clickNode(ui, "倍速 1.00×")
            assertNotNull("Speed menu still offers playback rates", awaitNode(ui, "1.5×"))
        } finally {
            scenario.close()
        }
    }

    @Test fun networkSettingsGearAndScriptParserSubpageStayInsideNetworkSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.uiAutomation
        val scenario = ActivityScenario.launch<NetworkHomeActivity>(Intent(context, NetworkHomeActivity::class.java))
        try {
            clickNode(ui, "\u7f51\u64ad\u8bbe\u7f6e")
            assertNotNull("Network settings heading is visible", awaitNode(ui, "\u7f51\u64ad\u8bbe\u7f6e"))
            assertNotNull("Website management is visible on the parent settings page", awaitNode(ui, "\u89c6\u9891\u7f51\u7ad9"))
            assertNotNull("Independent script configuration card appears above download location", awaitNode(ui, "\u811a\u672c\u914d\u7f6e"))
            clickNode(ui, "\u6253\u5f00\u811a\u672c\u914d\u7f6e")
            assertNotNull("Script and parser subpage heading is visible", awaitNode(ui, "\u811a\u672c\u4e0e\u89e3\u6790\u8bbe\u7f6e"))
            assertNotNull("Script configuration is on the subpage", awaitNode(ui, "\u811a\u672c\u914d\u7f6e"))
            assertNotNull("Parser source settings are on the subpage", awaitNode(ui, "\u89e3\u6790\u6e90"))
            assertNull("Download folder controls stay on the parent settings page", findNode(ui.rootInActiveWindow, "\u4e0b\u8f7d\u4f4d\u7f6e"))
            instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            ui.waitForIdle(500, 5000)
            assertNotNull("Back returns one level to Network settings", awaitNode(ui, "\u7f51\u64ad\u8bbe\u7f6e"))
        } finally {
            scenario.close()
        }
    }

    @Test fun networkTabsWorkAndWebsiteSelectorOmitsDuplicateSettingsEntry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val scenario = ActivityScenario.launch<NetworkHomeActivity>(Intent(context, NetworkHomeActivity::class.java))
        try {
            val ui = instrumentation.uiAutomation
            assertNotNull("Network Playback heading is visible", awaitNode(ui, "网络播放"))
            val activeSiteName = NetworkSites.load(context).first { it.id == NetworkSites.selected(context) }.name
            assertNotNull("Search control is available for the selected website", awaitNode(ui, "搜索${activeSiteName}视频"))
            assertNotNull("Search history action is available", awaitNode(ui, "搜索历史"))
            assertNotNull("Network settings gear is available", awaitNode(ui, "\u7f51\u64ad\u8bbe\u7f6e"))
            assertNotNull("Three-dot website selector is available", awaitNode(ui, "\u9009\u62e9\u641c\u7d22\u7f51\u7ad9"))
            clickNode(ui, "\u7f51\u64ad\u8bbe\u7f6e")
            assertNotNull("Network gear opens Network settings", awaitNode(ui, "\u7f51\u64ad\u8bbe\u7f6e"))
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            ui.waitForIdle(500, 5000)
            clickNode(ui, "\u9009\u62e9\u641c\u7d22\u7f51\u7ad9")
            ui.waitForIdle(500, 5000)
            ui.waitForIdle(250, 3000)
            assertNull("Network settings are not duplicated in the website selector", findTextNode(ui.rootInActiveWindow, "\u7f51\u64ad\u8bbe\u7f6e"))
            val selectedSiteLabel = "✓ ${NetworkSites.load(context).first { it.id == NetworkSites.selected(context) }.name}"
            assertNotNull("Website selector exposes configured websites", awaitNode(ui, selectedSiteLabel))
            clickNode(ui, "腾讯视频")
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
            assertNotNull("Playlist list opens even when retained records exist", awaitNode(ui, "\u64ad\u653e\u5217\u8868"))
            clickNode(ui, "收藏")
            assertNotNull("Favorites list opens", awaitNode(ui, "我的收藏"))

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

    private fun findPlayerView(view: View): androidx.media3.ui.PlayerView? {
        if (view is androidx.media3.ui.PlayerView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findPlayerView(view.getChildAt(index))?.let { return it }
        return null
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
            return normalized == label || normalized?.removePrefix("\u2713 ") == label
        }
        if (matches(node.text) || matches(node.contentDescription)) return node
        for (index in 0 until node.childCount) findNode(node.getChild(index), label)?.let { return it }
        return null
    }

    private fun findTextNode(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString()?.substringBefore(",")?.trim() == label) return node
        for (index in 0 until node.childCount) findTextNode(node.getChild(index), label)?.let { return it }
        return null
    }

    private fun collectLabels(node: AccessibilityNodeInfo?, target: MutableList<String>) {
        if (node == null) return
        node.text?.toString()?.takeIf(String::isNotBlank)?.let(target::add)
        node.contentDescription?.toString()?.takeIf(String::isNotBlank)?.let(target::add)
        for (index in 0 until node.childCount) collectLabels(node.getChild(index), target)
    }
}
