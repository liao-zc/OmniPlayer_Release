package com.omniplayer

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.movie.MovieSource
import com.omniplayer.movie.MovieSourceRefreshService
import com.omniplayer.movie.MovieSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class MovieSourceRefreshLifecycleTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun globalRefreshContinuesAfterSettingsScreenCloses() = assertRefreshContinues(global = true)

    @Test fun singleSourceRefreshContinuesAfterSettingsScreenCloses() = assertRefreshContinues(global = false)

    @Test fun healthySourceHidesSuccessTextAndFailedSourceKeepsItsMessage() {
        val previous = MovieSources.load(context)
        try {
            assertSourceMessage(
                MovieSource(
                    "healthy-status-ui",
                    "Healthy status fixture",
                    "http://127.0.0.1:1/config",
                    available = true,
                    checkMessage = "\u53ef\u7528 \u00b7 \u641c\u7d22\u7ed3\u679c\u548c\u64ad\u653e\u7ebf\u8def\u6b63\u5e38"
                ),
                visible = false
            )
            assertSourceMessage(
                MovieSource(
                    "failed-status-ui",
                    "Failed status fixture",
                    "http://127.0.0.1:1/config",
                    available = false,
                    checkMessage = "\u57df\u540d\u89e3\u6790\u5931\u8d25"
                ),
                visible = true
            )
        } finally {
            MovieSources.save(context, previous)
        }
    }

    private fun assertSourceMessage(source: MovieSource, visible: Boolean) {
        MovieSources.save(context, listOf(source))
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val settings = androidx.test.core.app.ActivityScenario.launch(com.omniplayer.movie.MovieSettingsActivity::class.java)
        try {
            ui.waitForIdle(300, 5_000)
            val messageNode = findNode(ui.rootInActiveWindow, source.checkMessage)
            if (visible) assertNotNull("Failed source message should remain visible", messageNode)
            else assertNull("Healthy source success message should be hidden", messageNode)
        } finally {
            settings.onActivity { it.finish() }
            await("settings screen did not close") {
                settings.state == androidx.lifecycle.Lifecycle.State.DESTROYED
            }
        }
    }

    private fun assertRefreshContinues(global: Boolean) {
        val previous = MovieSources.load(context)
        val server = ServerSocket(0)
        val requestReceived = CountDownLatch(1)
        val allowResponse = CountDownLatch(1)
        val responseSent = CountDownLatch(1)
        val source = MovieSource("refresh-lifecycle", "Refresh lifecycle fixture", "http://127.0.0.1:${server.localPort}/config")
        val serverThread = Thread {
            runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    reader.readLine()
                    while (reader.readLine().orEmpty().isNotEmpty()) Unit
                    requestReceived.countDown()
                    allowResponse.await(20, TimeUnit.SECONDS)
                    val body = "{\"sites\":[]}"
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                    responseSent.countDown()
                }
            }
        }.apply { isDaemon = true; start() }
        MovieSources.save(context, listOf(source))
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val settings = androidx.test.core.app.ActivityScenario.launch(com.omniplayer.movie.MovieSettingsActivity::class.java)
        val isRefreshRunning = {
            if (global) MovieSourceRefreshService.isRefreshingAll(context)
            else MovieSourceRefreshService.isRunning(context, source.id)
        }
        try {
            if (global) MovieSourceRefreshService.start(context)
            else MovieSourceRefreshService.startSource(context, source.id)
            await("refresh did not start") { isRefreshRunning() }
            assertEquals("Source check never reached the delayed endpoint", true, requestReceived.await(8, TimeUnit.SECONDS))
            settings.onActivity { it.finish() }
            await("settings screen did not close") {
                settings.state == androidx.lifecycle.Lifecycle.State.DESTROYED
            }

            assertEquals("Refresh must remain active after settings exits", true, isRefreshRunning())
            assertEquals("The delayed endpoint must still be serving the refresh", false, responseSent.await(200, TimeUnit.MILLISECONDS))
            allowResponse.countDown()

            await("refresh did not finish after the endpoint responded", timeoutMs = 15_000) {
                !isRefreshRunning()
            }
            assertEquals(true, responseSent.count == 0L)
            assertEquals(false, MovieSources.load(context).single().available)
        } finally {
            settings.close()
            allowResponse.countDown()
            server.close()
            serverThread.join(1_000)
            MovieSources.save(context, previous)
        }
    }

    private fun findNode(root: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.text?.toString() == label || root.contentDescription?.toString() == label) return root
        for (index in 0 until root.childCount) findNode(root.getChild(index), label)?.let { return it }
        return null
    }

    private fun await(message: String, timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError(message)
    }
}
