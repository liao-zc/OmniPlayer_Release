package com.omniplayer

import android.content.Intent
import android.accessibilityservice.AccessibilityService
import android.view.View
import android.view.ViewGroup
import android.view.TextureView
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkHomeActivity
import com.omniplayer.network.NetworkSites
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.NetworkDetailActivity
import com.omniplayer.network.NetworkLibrary
import com.omniplayer.network.NetworkDownloads
import com.omniplayer.network.NetworkParseSources
import com.omniplayer.network.NetworkWebPlayerActivity
import com.omniplayer.network.model.NetworkEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference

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
                assertEquals("The app does not force rotation without encoded video metadata", 0f, playerView.videoSurfaceView?.rotation ?: 0f, 0f)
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
                "音轨和字幕选择", "倍速 1.00×", "剧集列表", "收藏", "下载", "全屏"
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

    @Test fun networkPlayerFullscreenVerticalGestureChangesSystemVolume() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.uiAutomation
        val audio = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        val maximum = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        val initial = (maximum / 2).coerceAtLeast(1)
        audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, initial, 0)
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, "https://media.example/gesture-check.mp4")
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, "Gesture check")
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        try {
            clickNode(ui, "\u5168\u5c4f")
            assertNotNull("Fullscreen controls are shown", awaitNode(ui, "\u9000\u51fa\u5168\u5c4f"))
            val bounds = IntArray(4)
            scenario.onActivity { activity ->
                val playerView = findPlayerView(activity.window.decorView) ?: throw AssertionError("Player surface is unavailable")
                val location = IntArray(2)
                playerView.getLocationOnScreen(location)
                bounds[0] = location[0]
                bounds[1] = location[1]
                bounds[2] = playerView.width
                bounds[3] = playerView.height
            }
            assertTrue("Player surface has a fullscreen touch area", bounds[2] > 0 && bounds[3] > 0)
            val x = bounds[0] + bounds[2] / 8
            val fromY = bounds[1] + bounds[3] * 3 / 4
            val toY = bounds[1] + bounds[3] / 2
            val downTime = android.os.SystemClock.uptimeMillis()
            fun sendTouch(action: Int, y: Float, offsetMs: Long) {
                val event = android.view.MotionEvent.obtain(downTime, downTime + offsetMs, action, x.toFloat(), y, 0)
                instrumentation.sendPointerSync(event)
                event.recycle()
            }
            sendTouch(android.view.MotionEvent.ACTION_DOWN, fromY.toFloat(), 0)
            for (step in 1..10) {
                val y = fromY + (toY - fromY) * step / 10f
                sendTouch(android.view.MotionEvent.ACTION_MOVE, y, step * 50L)
            }
            sendTouch(android.view.MotionEvent.ACTION_UP, toY.toFloat(), 600)
            val deadline = System.currentTimeMillis() + 3_000
            while (audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) <= initial && System.currentTimeMillis() < deadline) Thread.sleep(50)
            assertTrue("Fullscreen upward swipe raises system media volume", audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) > initial)
        } finally {
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, initial, 0)
            scenario.close()
        }
    }

    @Test fun networkPlayerShowsAllParserLinesAndUsesTheChosenLineForTheCurrentEpisode() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.uiAutomation
        val oldWasExplicit = NetworkParseSources.hasExplicitSelection(context)
        val oldSelection = NetworkParseSources.selected(context)
        val episode = NetworkEpisode("line-test-episode", "第1集", "https://www.youku.com/show_page/id_line-test.html")
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, "https://media.example/line-test.mp4")
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, "线路测试 - 第1集")
            .putExtra(NetworkPlayerActivity.EXTRA_SERIES_TITLE, "线路测试")
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, "优酷")
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "youku")
            .putExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
            .putExtra(NetworkPlayerActivity.EXTRA_EPISODES, """[{"id":"line-test-episode","title":"第1集","url":"https://www.youku.com/show_page/id_line-test.html"}]""")
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        val launchedWebPlayer = java.util.concurrent.atomic.AtomicReference<NetworkWebPlayerActivity?>()
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.RESUMED && activity is NetworkWebPlayerActivity) launchedWebPlayer.set(activity)
        }
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(callback)
        try {
            clickNode(ui, "解析源")
            assertNotNull("Automatic parsing remains available as the default", awaitNode(ui, "自动解析（默认）"))
            assertNotNull("Every enabled source is numbered in order", awaitNode(ui, "线路1 · 无损云解析"))
            assertNotNull("The next enabled source has its own stable line number", awaitNode(ui, "线路2 · 臻享解析"))
            clickNode(ui, "线路2 · 臻享解析")
            assertTrue("The chosen parser is persisted", NetworkParseSources.selected(context) == "jx-aibox")
            val deadline = System.currentTimeMillis() + 8_000
            while (launchedWebPlayer.get() == null && System.currentTimeMillis() < deadline) Thread.sleep(100)
            val webPlayer = launchedWebPlayer.get() ?: throw AssertionError("Selecting a parser did not open the in-app resolver")
            instrumentation.runOnMainSync {
                assertEquals("jx-aibox", webPlayer.intent.getStringExtra(NetworkWebPlayerActivity.EXTRA_SELECTED_PARSE_SOURCE_ID))
                val field = NetworkWebPlayerActivity::class.java.getDeclaredField("webView").apply { isAccessible = true }
                val view = field.get(webPlayer) as android.webkit.WebView
                assertTrue("The selected parser page is loaded for the selected episode", view.url.orEmpty().startsWith("https://aibox.eu.org/?url="))
            }
        } finally {
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(callback)
            launchedWebPlayer.get()?.let { instrumentation.runOnMainSync { it.finish() } }
            scenario.close()
            if (oldWasExplicit) NetworkParseSources.select(context, oldSelection) else NetworkParseSources.setAutomatic(context)
        }
    }

    @Test fun networkDetailFavoriteIsSavedIntoTheSharedFavoritesList() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "network-detail-favorite-ui-test"
        val url = "https://www.youku.com/show_page/id_favorite-ui-test.html"
        NetworkLibrary.favorites(context).filter { it.id == id || it.url == url }
            .forEach { NetworkLibrary.remove(context, NetworkLibrary.FAVORITES_KEY, it.id) }
        val intent = Intent(context, NetworkDetailActivity::class.java)
            .putExtra(NetworkDetailActivity.EXTRA_VIDEO_ID, id)
            .putExtra(NetworkDetailActivity.EXTRA_TITLE, "收藏界面验收")
            .putExtra(NetworkDetailActivity.EXTRA_PAGE_URL, url)
            .putExtra(NetworkDetailActivity.EXTRA_SITE_ID, "youku")
        val scenario = ActivityScenario.launch<NetworkDetailActivity>(intent)
        try {
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            clickNode(ui, "收藏")
            assertTrue("Detail favorite is available in the shared favorites store", NetworkLibrary.favorites(context).any { it.id == id && it.url == url })
            assertNotNull("Favorite action changes to remove state", awaitNode(ui, "取消收藏"))
        } finally {
            scenario.close()
            NetworkLibrary.favorites(context).filter { it.id == id || it.url == url }
                .forEach { NetworkLibrary.remove(context, NetworkLibrary.FAVORITES_KEY, it.id) }
        }
    }

    @Test fun networkPlayerDownloadActionShowsPauseAndResumeState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val server = ServerSocket(0)
        Thread {
            runCatching {
                while (!server.isClosed) {
                    val socket = server.accept()
                    Thread {
                        runCatching {
                            socket.use { client ->
                                val output = client.getOutputStream()
                                output.write("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: 104857600\r\nConnection: close\r\n\r\n".toByteArray())
                                output.flush()
                                while (!client.isClosed) { output.write(0); output.flush(); Thread.sleep(100) }
                            }
                        }
                    }.apply { isDaemon = true; start() }
                }
            }
        }.apply { isDaemon = true; start() }
        val mediaUrl = "http://127.0.0.1:${server.localPort}/media.mp4"
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, mediaUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, "下载按钮状态验收")
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        try {
            clickNode(ui, "下载")
            val deadline = System.currentTimeMillis() + 8_000
            while (NetworkDownloads.list(context).none { it.url == mediaUrl } && System.currentTimeMillis() < deadline) Thread.sleep(100)
            val task = NetworkDownloads.list(context).firstOrNull { it.url == mediaUrl }
            assertNotNull("The playback page creates a task for the active media", task)
            clickNode(ui, "暂停下载")
            assertEquals("paused", NetworkDownloads.list(context).first { it.url == mediaUrl }.status)
            assertNotNull("Paused task remains visible to resume", awaitNode(ui, "继续下载"))
            clickNode(ui, "继续下载")
            assertEquals("downloading", NetworkDownloads.list(context).first { it.url == mediaUrl }.status)
            assertTrue("Download action remains associated with its original task", task!!.id == NetworkDownloads.list(context).first { it.url == mediaUrl }.id)
        } finally {
            NetworkDownloads.list(context).filter { it.url == mediaUrl }.forEach { NetworkDownloads.delete(context, it.id, removeFile = true) }
            server.close()
            scenario.close()
        }
    }
    @Test fun networkTaskRowsCanResumeAndPlayWithSavedRequestHeaders() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val title = "网络任务行验收"
        val taskId = "network-task-row-${System.currentTimeMillis()}"
        val url = "http://127.0.0.1:1/task-row.mp4"
        val preferences = context.getSharedPreferences("network-player-downloads", 0)
        val previousTasks = preferences.getString("tasks", null)
        val row = org.json.JSONObject()
            .put("id", taskId)
            .put("title", title)
            .put("url", url)
            .put("path", "${context.cacheDir}/$taskId/task-row.mp4")
            .put("site", "全网视频")
            .put("created", System.currentTimeMillis())
            .put("bytes", 0)
            .put("total", 1024)
            .put("speed", 0)
            .put("status", "paused")
            .put("rootPath", "")
            .put("headers", org.json.JSONObject()
                .put("User-Agent", "OmniPlayer task-row test")
                .put("Referer", "https://go.88lin.eu.org/vip/episode")
                .put("Origin", "https://go.88lin.eu.org")
                .put("Cookie", "fixture=session"))
        preferences.edit().putString("tasks", org.json.JSONArray().put(row).toString()).commit()
        val playerIntent = AtomicReference<Intent?>()
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.RESUMED && activity is NetworkPlayerActivity) {
                playerIntent.set(activity.intent)
                activity.finish()
            }
        }
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(callback)
        val scenario = ActivityScenario.launch<NetworkHomeActivity>(Intent(context, NetworkHomeActivity::class.java))
        try {
            val ui = instrumentation.uiAutomation
            clickNode(ui, "任务")
            assertNotNull("Paused network task exposes a continue-download control", awaitNode(ui, "开始或继续下载 $title"))
            assertNotNull("Paused network task exposes an in-app playback control", awaitNode(ui, "在线播放 $title"))
            clickNode(ui, "在线播放 $title")
            val playbackDeadline = System.currentTimeMillis() + 5_000
            while (playerIntent.get() == null && System.currentTimeMillis() < playbackDeadline) Thread.sleep(100)
            val playback = playerIntent.get() ?: throw AssertionError("Task playback did not open the in-app player")
            assertEquals(url, playback.getStringExtra(NetworkPlayerActivity.EXTRA_URL))
            assertEquals("全网视频", playback.getStringExtra(NetworkPlayerActivity.EXTRA_SITE))
            assertEquals("OmniPlayer task-row test", playback.getStringExtra(NetworkPlayerActivity.EXTRA_USER_AGENT))
            assertEquals("https://go.88lin.eu.org/vip/episode", playback.getStringExtra(NetworkPlayerActivity.EXTRA_REFERER))
            assertEquals("https://go.88lin.eu.org", playback.getStringExtra(NetworkPlayerActivity.EXTRA_ORIGIN))
            assertEquals("fixture=session", playback.getStringExtra(NetworkPlayerActivity.EXTRA_COOKIE))
            clickNode(ui, "任务")
            clickNode(ui, "开始或继续下载 $title")
            val resumed = NetworkDownloads.list(context).firstOrNull { it.id == taskId }
            assertNotNull("Continue action keeps the task in the download list", resumed)
            assertTrue("Continue action changes the paused task state", resumed!!.status != "paused")
        } finally {
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(callback)
            NetworkDownloads.delete(context, taskId, removeFile = false)
            if (previousTasks == null) preferences.edit().remove("tasks").commit()
            else preferences.edit().putString("tasks", previousTasks).commit()
            scenario.close()
        }
    }

    @Test fun webPlaybackShowsLoadingRetryAndReturnActionsInsteadOfABlankBlackScreen() {
        withLocalResolverPage { "" }.use { page ->
            val scenario = ActivityScenario.launch<NetworkWebPlayerActivity>(resolverIntent(page.url))
            try {
                val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
                // Retry and return appear only inside the native player's nonempty status overlay.
                assertNotNull("A waiting resolver shows a status and retry action", awaitNode(ui, "重试"))
                assertNotNull("The waiting player can return to the episode list", awaitNode(ui, "返回"))
            } finally {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<NetworkPlayerActivity>().forEach { it.finish() }
                }
                scenario.close()
            }
        }
    }

    @Test fun scriptVideoReturnsToTheWaitingNativePlayer() {
        withLocalResolverPage { pageUrl ->
            val mediaUrl = pageUrl.replace("/page", "/media.mp4")
            "OmniMediaResolver.onCandidates(JSON.stringify({selectedPageVideo:true,activeVideo:'$mediaUrl',resources:['$mediaUrl']}))"
        }.use { page ->
            val player = AtomicReference<NetworkPlayerActivity?>()
            val monitor = ActivityLifecycleCallback { activity, stage ->
                if (stage == Stage.RESUMED && activity is NetworkPlayerActivity) player.set(activity)
            }
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(monitor)
            val scenario = ActivityScenario.launch<NetworkWebPlayerActivity>(resolverIntent(page.url))
            try {
                val mediaUrl = page.url.replace("/page", "/media.mp4")
                val deadline = System.currentTimeMillis() + 10_000
                while (System.currentTimeMillis() < deadline && player.get()?.intent?.getStringExtra(NetworkPlayerActivity.EXTRA_URL) != mediaUrl) {
                    Thread.sleep(100)
                }
                assertEquals("Script media reaches the existing native player", mediaUrl,
                    player.get()?.intent?.getStringExtra(NetworkPlayerActivity.EXTRA_URL))
                assertNotNull("Parser selection returns after extraction finishes",
                    awaitNode(InstrumentationRegistry.getInstrumentation().uiAutomation, "解析源"))
            } finally {
                ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(monitor)
                player.get()?.let { InstrumentationRegistry.getInstrumentation().runOnMainSync { it.finish() } }
                scenario.close()
            }
        }
    }

    @Test fun failedDirectMediaStaysInTheNativePlayerWithRetryAndReturn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, "http://127.0.0.1:1/missing.mp4")
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, "Playback failure")
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        try {
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            assertNotNull("A media failure offers a retry inside the player", awaitNode(ui, "重试", 30_000))
            assertNotNull("A media failure offers a return inside the player", awaitNode(ui, "返回", 30_000))
            scenario.onActivity { activity ->
                assertNotNull("The failed media remains on the native player screen", findPlayerView(activity.window.decorView))
            }
        } finally {
            scenario.close()
        }
    }

    @Test fun emptyScriptResultStaysOnTheNativePlayerWithAnAction() {
        withLocalResolverPage { _ ->
            "OmniMediaResolver.onAccessRestricted('站点要求会员，请返回剧集列表')"
        }.use { page ->
            val player = AtomicReference<NetworkPlayerActivity?>()
            val monitor = ActivityLifecycleCallback { activity, stage ->
                if (stage == Stage.RESUMED && activity is NetworkPlayerActivity) player.set(activity)
            }
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(monitor)
            val scenario = ActivityScenario.launch<NetworkWebPlayerActivity>(resolverIntent(page.url))
            try {
                val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
                assertNotNull("The native player shows the final extraction reason",
                    awaitNode(ui, "此视频受站点权限限制"))
                assertNotNull("The native player offers a return action", awaitNode(ui, "返回"))
                assertEquals("An empty result never becomes a media URL", "",
                    player.get()?.intent?.getStringExtra(NetworkPlayerActivity.EXTRA_URL))
            } finally {
                ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(monitor)
                player.get()?.let { InstrumentationRegistry.getInstrumentation().runOnMainSync { it.finish() } }
                scenario.close()
            }
        }
    }

    private fun resolverIntent(pageUrl: String): Intent =
        Intent(InstrumentationRegistry.getInstrumentation().targetContext, NetworkWebPlayerActivity::class.java)
            .putExtra(NetworkWebPlayerActivity.EXTRA_URL, pageUrl)
            .putExtra(NetworkWebPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, pageUrl)
            .putExtra(NetworkWebPlayerActivity.EXTRA_TITLE, "本地解析验收")
            .putExtra(NetworkWebPlayerActivity.EXTRA_TEST_HOLD, true)
            .putExtra(NetworkWebPlayerActivity.EXTRA_FALLBACK_URLS, arrayListOf<String>())

    private class LocalResolverPage(val url: String, private val server: ServerSocket, private val worker: Thread) : AutoCloseable {
        override fun close() {
            server.close()
            worker.join(2_000)
        }
    }

    private fun withLocalResolverPage(script: (String) -> String): LocalResolverPage {
        val server = ServerSocket(0)
        val url = "http://127.0.0.1:${server.localPort}/page"
        val body = "<html><body><script>setTimeout(function(){${script(url)}},500)</script></body></html>"
        val worker = Thread {
            runCatching {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) Unit
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    socket.getOutputStream().write(
                        "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8)
                    )
                    socket.getOutputStream().write(bytes)
                }
            }
        }.apply { start() }
        return LocalResolverPage(url, server, worker)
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

    @Test fun networkTabsWorkAndWebsiteSelectorListsSites() {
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
            val selectedSiteLabel = "✓ ${NetworkSites.load(context).first { it.id == NetworkSites.selected(context) }.name}"
            assertNotNull("Website selector exposes configured websites", awaitNode(ui, selectedSiteLabel))
            clickNode(ui, "腾讯视频")
            assertTrue("Selected website is persisted", NetworkSites.selected(context) == "tencent")
            assertNotNull("Play navigation is visible", awaitNode(ui, "播放"))
            assertNotNull("Task navigation is visible", awaitNode(ui, "任务"))
            assertNotNull("Favorites navigation is visible", awaitNode(ui, "收藏"))
            assertNotNull("History navigation is visible", awaitNode(ui, "历史"))

            clickBottomNavigation(ui, "历史")
            assertNotNull("History list opens", awaitNode(ui, "播放历史"))
            clickBottomNavigation(ui, "任务")
            assertNotNull("Task list opens without leaving the network feature", awaitNode(ui, "下载任务"))
            clickBottomNavigation(ui, "播放")
            assertNotNull("Playlist list opens even when retained records exist", awaitNode(ui, "\u64ad\u653e\u5217\u8868"))
            clickBottomNavigation(ui, "收藏")
            assertNotNull("Favorites list opens", awaitNode(ui, "我的收藏"))

        } finally {
            scenario.close()
        }
    }

    @Test fun eachOfficialWebsiteShowsHomepageRecommendationCardsWithoutSearchChrome() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val previousSiteId = NetworkSites.selected(context)
        val scenario = ActivityScenario.launch<NetworkHomeActivity>(Intent(context, NetworkHomeActivity::class.java))
        try {
            val ui = instrumentation.uiAutomation
            val providers = NetworkSites.defaults.filter { it.id in setOf("tencent", "iqiyi", "bilibili", "mango", "youku") }
            providers.forEach { site ->
                clickNode(ui, "\u9009\u62e9\u641c\u7d22\u7f51\u7ad9")
                clickNode(ui, site.name)
                val recommendation = awaitNodeWithPrefix(ui, "\u6253\u5f00\u63a8\u8350\uff1a", 45_000)
                assertNotNull("${site.name} homepage loads a playable recommendation card", recommendation)
                val root = ui.rootInActiveWindow
                assertNull("${site.name} homepage has no recommendation heading", findNode(root, "${site.name} 推荐"))
                assertNull("${site.name} homepage hides search-result sorting", findNode(root, "排序："))
                assertNull("${site.name} homepage hides the relevance-sort option", findNode(root, "匹配度"))
            }
        } finally {
            scenario.close()
            NetworkSites.select(context, previousSiteId)
        }
    }

    private fun clickNode(ui: android.app.UiAutomation, label: String) {
        val node = awaitNode(ui, label) ?: throw AssertionError("Missing accessible UI element: $label")
        clickNode(ui, node)
    }

    private fun clickBottomNavigation(ui: android.app.UiAutomation, label: String) {
        val screenHeight = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.heightPixels
        val root = ui.rootInActiveWindow
        val node = findBottomNavigationNode(root, label, screenHeight - 300)
            ?: throw AssertionError("Missing bottom navigation item: $label")
        clickNode(ui, node)
    }

    private fun findBottomNavigationNode(node: AccessibilityNodeInfo?, label: String, minimumTop: Int): AccessibilityNodeInfo? {
        if (node == null) return null
        val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
        val textMatches = node.text?.toString()?.trim() == label || node.contentDescription?.toString()?.trim() == label
        if (textMatches && bounds.top >= minimumTop && node.isEnabled) return node
        for (index in 0 until node.childCount) {
            findBottomNavigationNode(node.getChild(index), label, minimumTop)?.let { return it }
        }
        return null
    }

    private fun clickNode(ui: android.app.UiAutomation, node: AccessibilityNodeInfo) {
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

    private fun awaitNode(ui: android.app.UiAutomation, label: String, timeoutMs: Long = 8_000): AccessibilityNodeInfo? {
        val deadline = System.currentTimeMillis() + timeoutMs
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

    private fun awaitNodeWithPrefix(ui: android.app.UiAutomation, prefix: String, timeoutMs: Long): AccessibilityNodeInfo? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var root: AccessibilityNodeInfo? = null
        while (System.currentTimeMillis() < deadline) {
            root = ui.rootInActiveWindow
            findNodeWithPrefix(root, prefix)?.let { return it }
            Thread.sleep(250)
        }
        val visible = buildList { collectLabels(root, this) }.distinct().take(80)
        android.util.Log.e("NetworkPlaybackUiTest", "Missing content description starting with '$prefix'; visible=$visible")
        return null
    }

    private fun findNodeWithPrefix(node: AccessibilityNodeInfo?, prefix: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.contentDescription?.toString()?.startsWith(prefix) == true) return node
        for (index in 0 until node.childCount) findNodeWithPrefix(node.getChild(index), prefix)?.let { return it }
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

    private fun collectLabels(node: AccessibilityNodeInfo?, target: MutableList<String>) {
        if (node == null) return
        node.text?.toString()?.takeIf(String::isNotBlank)?.let(target::add)
        node.contentDescription?.toString()?.takeIf(String::isNotBlank)?.let(target::add)
        for (index in 0 until node.childCount) collectLabels(node.getChild(index), target)
    }
}
