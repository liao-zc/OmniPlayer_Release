package com.omniplayer

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.omniplayer.movie.MovieHomeActivity
import com.omniplayer.movie.MovieLibrary
import com.omniplayer.movie.MovieRecord
import com.omniplayer.movie.MovieSource
import com.omniplayer.movie.MovieSources
import com.omniplayer.core.media.PlaybackProgressGatewayRegistry
import com.omniplayer.core.media.PlaybackLibraryEntry
import com.omniplayer.core.media.PlaybackLibraryGatewayRegistry
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.media.MediaDownloadRequest
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.NetworkLibrary
import com.omniplayer.network.NetworkDownloads
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.ClassRule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class MovieFeatureUiTest {
    @Test fun sourceMenuAndLibraryTabsUseDedicatedMovieControls() {
        val scenario = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        try {
            checkNode(ui, "影视播放")
            clickNode(ui, "选择影视接口源")
            checkNode(ui, "本地影视源")
            clickNode(ui, "本地影视源")

            listOf("任务", "收藏", "历史").forEach { tab ->
                clickNode(ui, tab)
                checkNode(ui, "暂无记录")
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

    @Test fun movieTaskCardsAllowSelectingMultipleMovies() {
        val suffix = System.currentTimeMillis().toString()
        val first = MediaDownloadRequest(
            "movie-select-first-$suffix", "movie select first $suffix", "http://127.0.0.1:1/select-first-$suffix.mp4",
            "movie source", "movie"
        )
        val second = MediaDownloadRequest(
            "movie-select-second-$suffix", "movie select second $suffix", "http://127.0.0.1:1/select-second-$suffix.mp4",
            "movie source", "movie"
        )
        assertEquals(true, MediaDownloadGatewayRegistry.enqueue(context, first))
        assertEquals(true, MediaDownloadGatewayRegistry.enqueue(context, second))
        val scenario = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        try {
            clickNode(ui, "任务")
            assertNotNull("First movie task should render", awaitNode(ui, first.title, 8_000))
            assertNotNull("Second movie task should render", awaitNode(ui, second.title, 8_000))

            clickNode(ui, first.title)
            assertTrue("First task selection count should update: ${visibleLabels(ui.rootInActiveWindow)}", hasSelectionCount(ui, 1))
            clickNode(ui, second.title)
            assertTrue("Selecting another movie task keeps the first selected: ${visibleLabels(ui.rootInActiveWindow)}", hasSelectionCount(ui, 2))
        } finally {
            scenario.close()
            listOf(first.url, second.url).forEach { url ->
                NetworkDownloads.list(context).firstOrNull { it.url == url }?.let { NetworkDownloads.delete(context, it.id, true) }
                MovieLibrary.downloadRecords(context).filter { it.url == url }.forEach {
                    MovieLibrary.remove(context, MovieLibrary.DOWNLOAD_RECORDS_KEY, it.recordKey)
                }
            }
        }
    }

    @Test fun movieRecommendationsRemainVisibleWhenReturningFromTasks() {
        val title = "蜘蛛侠：本地搜索结果"
        val scenario = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        try {
            assertNotNull("Movie homepage recommendation should load", awaitNode(ui, title, 15_000))

            clickNode(ui, "任务")
            clickNode(ui, "播放")

            assertNotNull(
                "Returning from movie tasks should keep the previous recommendation",
                awaitNode(ui, title, 3_000)
            )
        } finally {
            scenario.close()
        }
    }

    @Test fun failedSourceCheckBlocksTheHomeSourcePicker() {
        val previous = MovieSources.load(context)
        val offline = MovieSource("health-offline", "Offline fixture", "http://127.0.0.1:1/config")
        MovieSources.save(context, listOf(offline))
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val settings = androidx.test.core.app.ActivityScenario.launch(com.omniplayer.movie.MovieSettingsActivity::class.java)
        try {
            checkNode(ui, "接口源")
            checkNode(ui, "刷新所有接口源")
            checkNode(ui, "添加接口源")
            clickNode(ui, "\u68c0\u67e5\u63a5\u53e3")
            val deadline = System.currentTimeMillis() + 8_000
            while (System.currentTimeMillis() < deadline && MovieSources.load(context).single().available != false) Thread.sleep(100)
            assertEquals(false, MovieSources.load(context).single().available)
            assertNull("The unavailable source cannot remain selected", MovieSources.selected(context))
            checkNode(ui, "Offline fixture")
        } finally {
            settings.close()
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
        assertEquals("dongli", MovieSources.selected(context, MovieSources.presets(context))?.id)
    }

    @Test fun searchAndEpisodeSelectionReachTheHostPlayer() {
        val scenario = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val title = "蜘蛛侠：本地搜索结果"
        try {
            awaitNode(ui, "影视播放") ?: throw AssertionError("Movie home did not render")
            checkNode(ui, "返回")
            checkNode(ui, "影播设置")
            assertNull("Movie search field has no sample placeholder", findNode(ui.rootInActiveWindow, "搜索影视，如：蜘蛛侠"))
            setText(ui, "蜘蛛侠")
            clickNode(ui, "搜索")
            awaitNode(ui, title, 15_000) ?: throw AssertionError(
                "Movie search result did not render; selected=${MovieSources.selected(context)?.id}; request=${lastFixtureRequest.get()}; visible=${visibleLabels(ui.rootInActiveWindow)}"
            )
            clickNode(ui, title)
            clickNode(ui, "本地线路 · 正片")
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            var player: NetworkPlayerActivity? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                player = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<NetworkPlayerActivity>().firstOrNull()
            }
            assertNotNull("Movie episode uses the host app's existing network player", player)
            val movieRecord = MovieLibrary.history(context).firstOrNull { it.provider?.headers?.get("X-Fixture-Token") == "movie-token" }
            assertNotNull("Opening playback records a movie history item", movieRecord)
            org.junit.Assert.assertFalse("Movie playback does not write network playback history", NetworkLibrary.history(context).any { it.title == movieRecord!!.title })
            val headers = org.json.JSONObject(player!!.intent.getStringExtra(NetworkPlayerActivity.EXTRA_HEADERS).orEmpty())
            assertEquals("movie-token", headers.optString("X-Fixture-Token"))
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<NetworkPlayerActivity>().forEach { it.finish() }
            }
            scenario.close()
        }
    }

    @Test fun movieHistoryResumesAndPersistsPlaybackProgress() {
        val record = MovieRecord(
            id = "resume-fixture",
            title = "蜘蛛侠：历史续播",
            url = "http://127.0.0.1:1/history.mp4",
            sourceName = "本地影视源",
            positionMs = 12_345,
            durationMs = 90_000,
            headers = mapOf("X-Fixture-Token" to "movie-token")
        )
        MovieLibrary.addHistory(context, record)
        val scenario = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ui = instrumentation.uiAutomation
        val playerMonitor = instrumentation.addMonitor(NetworkPlayerActivity::class.java.name, null, false)
        var player: NetworkPlayerActivity? = null
        try {
            clickNode(ui, "历史")
            clickNode(ui, record.title)
            instrumentation.waitForIdleSync()
            player = instrumentation.waitForMonitorWithTimeout(playerMonitor, 5_000) as? NetworkPlayerActivity
            assertNotNull("Movie history opens the shared network player", player)
            assertEquals(record.positionMs, player!!.intent.getLongExtra(NetworkPlayerActivity.EXTRA_POSITION, 0L))
            val headers = org.json.JSONObject(player!!.intent.getStringExtra(NetworkPlayerActivity.EXTRA_HEADERS).orEmpty())
            assertEquals("movie-token", headers.optString("X-Fixture-Token"))

            PlaybackProgressGatewayRegistry.update(context, "movie-cms", record.url, 23_000, 90_000)
            val updated = MovieLibrary.history(context).first { it.recordKey == record.recordKey }
            assertEquals(23_000L, updated.positionMs)
            assertEquals(90_000L, updated.durationMs)
        } finally {
            instrumentation.removeMonitor(playerMonitor)
            instrumentation.runOnMainSync { player?.finish() }
            scenario.close()
            MovieLibrary.remove(context, MovieLibrary.HISTORY_KEY, record.recordKey)
        }
    }

    @Test fun movieSearchPlaybackDownloadAndFavoriteRecordsStayInTheirOwnLists() {
        val suffix = System.currentTimeMillis().toString()
        val search = "movie search $suffix"
        val played = MovieRecord("play-$suffix", "movie play $suffix", "https://media.test/play-$suffix.mp4", "movie source")
        val downloaded = MovieRecord("download-$suffix", "movie download $suffix", "https://media.test/download-$suffix.mp4", "movie source")
        MovieLibrary.recordSearch(context, search, "movie source")
        MovieLibrary.addHistory(context, played)
        MovieLibrary.addDownloadHistory(context, downloaded)

        try {
            assertEquals(search, MovieLibrary.searchRecords(context).first { it.title == search }.title)
            assertEquals(played.recordKey, MovieLibrary.history(context).first { it.id == played.id }.recordKey)
            assertEquals(downloaded.recordKey, MovieLibrary.downloadRecords(context).first { it.id == downloaded.id }.recordKey)
            org.junit.Assert.assertFalse(MovieLibrary.history(context).any { it.id == downloaded.id })
            org.junit.Assert.assertFalse(MovieLibrary.downloadRecords(context).any { it.id == played.id })

            val playerFavorite = PlaybackLibraryEntry("favorite-$suffix", "movie favorite $suffix", "https://media.test/favorite-$suffix.mp4", "movie source")
            assertEquals(true, PlaybackLibraryGatewayRegistry.toggleFavorite(context, "movie-cms", playerFavorite))
            assertEquals(true, MovieLibrary.favorites(context).any { it.url == playerFavorite.url })
            assertEquals(false, NetworkLibrary.favorites(context).any { it.url == playerFavorite.url })
            PlaybackLibraryGatewayRegistry.toggleFavorite(context, "movie-cms", playerFavorite)
        } finally {
            MovieLibrary.remove(context, MovieLibrary.SEARCH_RECORDS_KEY, MovieLibrary.searchRecords(context).firstOrNull { it.title == search }?.recordKey.orEmpty())
            MovieLibrary.remove(context, MovieLibrary.HISTORY_KEY, played.recordKey)
            MovieLibrary.remove(context, MovieLibrary.DOWNLOAD_RECORDS_KEY, downloaded.recordKey)
        }
    }

    @Test fun movieDownloadsUseOnlyMovieTaskGroupAndWriteDownloadHistory() {
        val suffix = System.currentTimeMillis().toString()
        val activity = androidx.test.core.app.ActivityScenario.launch(MovieHomeActivity::class.java)
        val request = MediaDownloadRequest(
            "movie-download-$suffix", "movie download isolation $suffix", "http://127.0.0.1:1/$suffix.mp4",
            "movie source", "movie"
        )
        try {
            assertEquals(true, MediaDownloadGatewayRegistry.enqueue(context, request))
            val deadline = System.currentTimeMillis() + 5_000
            var task = NetworkDownloads.list(context).firstOrNull { it.url == request.url && it.category == "movie" }
            while (task == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(100)
                task = NetworkDownloads.list(context).firstOrNull { it.url == request.url && it.category == "movie" }
            }
            assertNotNull("The download is stored under the movie category", task)
            assertEquals(true, MediaDownloadGatewayRegistry.tasks(context, "movie").any { it.url == request.url })
            assertEquals(false, MediaDownloadGatewayRegistry.tasks(context, "").any { it.url == request.url })
            assertEquals(true, MovieLibrary.downloadRecords(context).any { it.url == request.url })
        } finally {
            NetworkDownloads.list(context).firstOrNull { it.url == request.url }?.let { NetworkDownloads.delete(context, it.id, true) }
            activity.close()
        }
    }

    private fun checkNode(ui: android.app.UiAutomation, label: String) {
        if (awaitNode(ui, label) == null) throw AssertionError("Missing UI item: $label")
    }

    private fun setText(ui: android.app.UiAutomation, value: String) {
        val node = awaitEditableNode(ui) ?: throw AssertionError("Missing editable search field")
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
            throw AssertionError("Could not enter search query")
        }
    }

    private fun awaitEditableNode(ui: android.app.UiAutomation, timeoutMs: Long = 8_000): AccessibilityNodeInfo? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            findEditableNode(ui.rootInActiveWindow)?.let { return it }
            Thread.sleep(150)
        }
        return null
    }

    private fun findEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isEditable) return root
        for (index in 0 until root.childCount) findEditableNode(root.getChild(index))?.let { return it }
        return null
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

    private fun visibleLabels(root: AccessibilityNodeInfo?): List<String> {
        if (root == null) return emptyList()
        return buildList {
            root.text?.toString()?.takeIf(String::isNotBlank)?.let(::add)
            root.contentDescription?.toString()?.takeIf(String::isNotBlank)?.let(::add)
            for (index in 0 until root.childCount) addAll(visibleLabels(root.getChild(index)))
        }.distinct().take(80)
    }

    private fun hasSelectionCount(ui: android.app.UiAutomation, count: Int): Boolean {
        val expected = "($count)"
        val deadline = System.currentTimeMillis() + 2_000
        while (System.currentTimeMillis() < deadline) {
            if (visibleLabels(ui.rootInActiveWindow).any { expected in it }) return true
            Thread.sleep(100)
        }
        return false
    }

    companion object {
        private lateinit var server: ServerSocket
        private lateinit var worker: Thread
        private lateinit var running: AtomicBoolean
        private lateinit var lastFixtureRequest: AtomicReference<String>
        private lateinit var context: Context
        private lateinit var previousSources: List<MovieSource>

        @ClassRule @JvmField val initialized = object : org.junit.rules.ExternalResource() {
            override fun before() {
                context = ApplicationProvider.getApplicationContext()
                previousSources = MovieSources.load(context)
                server = ServerSocket(0)
                running = AtomicBoolean(true)
                lastFixtureRequest = AtomicReference("")
                val port = server.localPort
                worker = Thread {
                    while (running.get()) runCatching {
                        server.accept().use { socket ->
                            val input = socket.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                            val request = input.readLine().orEmpty()
                            lastFixtureRequest.set(request)
                            val headers = mutableMapOf<String, String>()
                            while (true) {
                                val line = input.readLine().orEmpty()
                                if (line.isEmpty()) break
                                val separator = line.indexOf(':')
                                if (separator > 0) headers[line.substring(0, separator).lowercase()] = line.substring(separator + 1).trim()
                            }
                            val body = if (request.contains("/config")) {
                                """{"sites":[{"name":"Fixture CMS","api":"http://127.0.0.1:$port/provide/vod","type":1,"headers":{"X-Fixture-Token":"movie-token"}}]}"""
                            } else if (headers["x-fixture-token"] != "movie-token") {
                                """{"code":403,"list":[]}"""
                            } else {
                                """{"list":[{"vod_id":"spider-fixture","vod_name":"蜘蛛侠：本地搜索结果","vod_play_from":"本地线路","vod_play_url":"正片${'$'}http://127.0.0.1:$port/unavailable.mp4"}]}"""
                            }
                            val bytes = body.toByteArray(StandardCharsets.UTF_8)
                            socket.getOutputStream().apply {
                                write("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                                write(bytes)
                                flush()
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }
                MovieSources.save(context, listOf(MovieSource("ui-fixture", "本地影视源", "http://127.0.0.1:$port/config")))
                MovieSources.select(context, "ui-fixture")
            }

            override fun after() {
                running.set(false)
                server.close()
                worker.join(1_000)
                MovieSources.save(context, previousSources)
            }
        }
    }
}
