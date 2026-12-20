package com.omniplayer

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.movie.MovieHomeActivity
import com.omniplayer.movie.MovieLibrary
import com.omniplayer.movie.MovieHomeFeedCache
import com.omniplayer.movie.MovieHomeFeedSnapshot
import com.omniplayer.movie.MovieItem
import com.omniplayer.movie.MovieRecord
import com.omniplayer.movie.MovieSource
import com.omniplayer.movie.MovieSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MovieHomeFeatureUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun reopeningMovieHomeShowsCachedRecommendationsWithoutFetchingAgain() {
        val previousSources = MovieSources.load(context)
        val previousSelection = MovieSources.selected(context, previousSources)?.id
        val server = java.net.ServerSocket(0)
        val requestReceived = java.util.concurrent.CountDownLatch(1)
        val serverThread = Thread {
            runCatching { server.accept().use { requestReceived.countDown() } }
        }.apply { isDaemon = true; start() }
        val source = MovieSource("home-cache-${server.localPort}", "Cached home source", "http://127.0.0.1:${server.localPort}/config")
        val cachedTitle = "Cached item"
        MovieSources.save(context, listOf(source))
        MovieSources.select(context, source.id)
        MovieHomeFeedCache.put(
            source,
            MovieHomeFeedSnapshot(listOf(MovieItem("cached-home-item", cachedTitle, "", source.name, source.url)))
        )
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        try {
            repeat(2) {
                val home = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
                try {
                    checkNode(ui, cachedTitle)
                } finally {
                    home.close()
                }
            }
            assertEquals("Cached home entry must not issue a new recommendation request", false, requestReceived.await(1, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            MovieHomeFeedCache.remove(source)
            server.close()
            serverThread.join(1_000)
            MovieSources.save(context, previousSources)
            previousSelection?.let { MovieSources.select(context, it) }
        }
    }

    @Test fun sourceMenuAndLibraryTabsUseDedicatedMovieControls() {
            val eligibleSource = MovieSources.load(context).firstOrNull { it.enabled && it.available != false }
            assertNotNull("Movie home must offer an enabled source", eligibleSource)
            val scenario = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            try {
                checkNode(ui, "影视播放")
                clickNode(ui, "选择影视接口源")
                checkNode(ui, checkNotNull(eligibleSource).name)
                clickNode(ui, checkNotNull(eligibleSource).name)

                listOf("\u4efb\u52a1" to "\u6682\u65e0\u4e0b\u8f7d\u4efb\u52a1", "\u6536\u85cf" to "\u6682\u65e0\u8bb0\u5f55", "\u5386\u53f2" to "\u6682\u65e0\u8bb0\u5f55").forEach { (tab, emptyLabel) ->
                    clickNode(ui, tab)
                    checkNode(ui, emptyLabel)
                }
                clickNode(ui, "播放")
                org.junit.Assert.assertNull("Movie search field has no sample placeholder", findNode(ui.rootInActiveWindow, "\u641c\u7d22\u5f71\u89c6\uff0c\u5982\uff1a\u8718\u86db\u4fa0"))
            } finally {
                scenario.close()
            }
        }

    @Test fun movieTaskTabDoesNotRenderHistoryCards() {
            val record = MovieRecord("task-tab-isolation", "历史记录不应出现在任务", "https://media.test/history.mp4", "测试源")
            MovieLibrary.addHistory(context, record)
            val scenario = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            try {
                clickNode(ui, "任务")
                checkNode(ui, "暂无下载任务")
                assertNull("History entry must not leak into movie task list", findNode(ui.rootInActiveWindow, record.title))
            } finally {
                scenario.close()
                MovieLibrary.remove(context, MovieLibrary.HISTORY_KEY, record.recordKey)
            }
        }

    @Test fun failedSourceCheckBlocksTheHomeSourcePicker() {
            val previous = MovieSources.load(context)
            val server = java.net.ServerSocket(0)
            val serverThread = Thread {
                runCatching {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                        reader.readLine()
                        while (reader.readLine().orEmpty().isNotEmpty()) Unit
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            flush()
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val offline = MovieSource("health-offline", "Offline fixture", "http://127.0.0.1:${server.localPort}/config")
            MovieSources.save(context, listOf(offline))
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            val settings = androidx.test.core.app.ActivityScenario.launch(com.omniplayer.movie.MovieSettingsActivity::class.java)
            try {
                checkNode(ui, "接口源")
                checkNode(ui, "刷新所有接口源")
                checkNode(ui, "添加接口源")
                clickNode(ui, "\u68c0\u67e5\u63a5\u53e3")
                val deadline = System.currentTimeMillis() + 45_000
                while (System.currentTimeMillis() < deadline && MovieSources.load(context).single().available != false) Thread.sleep(100)
                assertEquals(false, MovieSources.load(context).single().available)
                assertNull("The unavailable source cannot remain selected", MovieSources.selected(context))
                checkNode(ui, "Offline fixture")
            } finally {
                settings.close()
                server.close()
                serverThread.join(1_000)
            }

            val home = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
            try {
                clickNode(ui, "\u9009\u62e9\u5f71\u89c6\u63a5\u53e3\u6e90")
                assertNull("Unavailable sources are omitted from the picker", findNode(ui.rootInActiveWindow, "Offline fixture"))
            } finally {
                home.close()
                MovieSources.save(context, previous)
            }
        }

    @Test fun defaultMovieSourceUsesThePresetThatPassedPlaybackAcceptance() {
            val dongliPreset = MovieSources.presets(context).single { it.id == "dongli" }
            assertEquals("dongli", MovieSources.selected(context, listOf(dongliPreset))?.id)
        }

    private fun checkNode(ui: android.app.UiAutomation, label: String) {
            if (awaitNode(ui, label) == null) throw AssertionError("Missing UI item: $label")
        }

    private fun clickNode(ui: android.app.UiAutomation, label: String) {
            val node = awaitNode(ui, label) ?: throw AssertionError("Missing UI item: $label")
            var candidate: AccessibilityNodeInfo? = node
            while (candidate != null && !candidate.isClickable) candidate = candidate.parent
            if (candidate?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                ui.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}").close()
            }
            ui.waitForIdle(300, 5_000)
        }

    private fun awaitNode(ui: android.app.UiAutomation, label: String, timeoutMs: Long = 8_000): AccessibilityNodeInfo? {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                findNode(ui.rootInActiveWindow, label)?.let { return it }
                Thread.sleep(150)
            }
            return null
        }

    private fun findNode(root: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (root == null) return null
            if (root.text?.toString() == label || root.contentDescription?.toString() == label) return root
            for (index in 0 until root.childCount) findNode(root.getChild(index), label)?.let { return it }
            return null
        }
}
