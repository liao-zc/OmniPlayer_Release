package com.omniplayer

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.AppUpdater
import com.omniplayer.core.SettingsStore
import com.omniplayer.network.NetworkDownloads
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.model.NetworkVideo
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class WeakNetworkRecoveryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private var autoUpdateCheck: Boolean? = null

    @Before fun disableAutomaticUpdateCheck() {
        val prefs = SettingsStore.prefs(context)
        autoUpdateCheck = prefs.all["auto-update-check"] as? Boolean
        prefs.edit().putBoolean("auto-update-check", false).commit()
    }

    @After fun restoreAutomaticUpdateCheck() {
        val edit = SettingsStore.prefs(context).edit()
        autoUpdateCheck?.let { edit.putBoolean("auto-update-check", it) } ?: edit.remove("auto-update-check")
        edit.commit()
    }

    @Test fun interruptedVideoDownloadAppendsOnlyTheMissingBytes() {
        val bytes = videoFixture()
        val cutAt = 48 * 1024
        ActivityScenario.launch(MainActivity::class.java).use {
            MediaServer(bytes.size.toLong(), cutAt).use { server ->
                server.start { output, offset, count -> output.write(bytes, offset.toInt(), count.toInt()) }
                val url = server.url("episode.mp4")
                val id = NetworkDownloads.enqueue(context, NetworkVideo("weak-test", "测试剧集", url, mediaUrl = url), "本地测试源")
                try {
                    await("视频任务续传完成") { NetworkDownloads.list(context).any { it.id == id && it.status == "completed" } }
                    val task = NetworkDownloads.list(context).single { it.id == id }
                    val file = File(task.path)
                    assertEquals(listOf(0L, cutAt.toLong()), server.offsets.toList())
                    assertArrayEquals(bytes, file.readBytes())
                    assertTrue(!File(task.path + ".part").exists())
                } finally {
                    NetworkDownloads.delete(context, id)
                }
            }
        }
    }

    @Test fun interruptedUpdateResumesAndValidatesTheInstallerHash() {
        val original = File(context.applicationInfo.sourceDir)
        val hash = sha256(original)
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        val target = File(context.cacheDir, "weak-update-${UUID.randomUUID()}.apk")
        val cutAt = 256 * 1024
        val prefs = SettingsStore.prefs(context)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            await("启动存储迁移结束") {
                var ready = false
                scenario.onActivity { ready = it.startupInitializedForTest }
                ready
            }
            MediaServer(original.length(), cutAt).use { server ->
                server.start { output, offset, count ->
                    RandomAccessFile(original, "r").use { file ->
                        file.seek(offset)
                        val buffer = ByteArray(64 * 1024)
                        var remaining = count
                        while (remaining > 0L) {
                            val size = minOf(buffer.size.toLong(), remaining).toInt()
                            file.readFully(buffer, 0, size)
                            output.write(buffer, 0, size)
                            if (offset == 0L && count == cutAt.toLong()) {
                                output.flush()
                                SystemClock.sleep(100L)
                            }
                            remaining -= size
                        }
                    }
                }
                val strings = mapOf(
                    "update-url" to server.url("update.apk"), "update-apk-path" to target.absolutePath,
                    "update-version" to version, "update-sha256" to hash, "update-state" to "queued",
                    "pending-update-apk" to null
                )
                val previous = prefs.all.filterKeys { it in strings || it in setOf("update-bytes", "update-total") }
                prefs.edit().apply { strings.forEach { (key, value) -> putString(key, value) } }.commit()
                try {
                    AppUpdater.start(context)
                    await("安装包校验完成", 45_000L) {
                        prefs.getString("update-state", "") in setOf("ready", "failed")
                    }
                    assertEquals(server.failures.joinToString(), listOf(0L, cutAt.toLong()), server.offsets.toList())
                    assertEquals("ready", prefs.getString("update-state", ""))
                    assertEquals(hash, prefs.getString("update-sha256", null))
                    assertEquals(hash, sha256(target))
                } finally {
                    AppUpdater.pause(context)
                    prefs.edit().apply {
                        (strings.keys + setOf("update-bytes", "update-total")).forEach { key ->
                            when (val value = previous[key]) {
                                is String -> putString(key, value)
                                is Long -> putLong(key, value)
                                else -> remove(key)
                            }
                        }
                    }.commit()
                    target.delete()
                    File(target.path + ".part").delete()
                }
            }
        }
    }

    @Test fun networkEpisodeReconnectsThenRendersAndAdvancesOnASlowLink() {
        val bytes = videoFixture()
        MediaServer(bytes.size.toLong()).use { server ->
            val playbackError = CountDownLatch(1)
            server.start(temporarilyUnavailable = { playbackError.count > 0L }) { output, offset, count ->
                val end = (offset + count).toInt()
                for (start in offset.toInt() until end step 4_096) {
                    output.write(bytes, start, minOf(4_096, end - start))
                    output.flush()
                    SystemClock.sleep(45L)
                }
            }
            val episodeUrl = server.url("series/episode-2.mp4")
            val intent = Intent(context, NetworkPlayerActivity::class.java)
                .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "network-fixture")
                .putExtra(NetworkPlayerActivity.EXTRA_TITLE, "测试剧集 第 2 集")
                .putExtra(NetworkPlayerActivity.EXTRA_SERIES_TITLE, "测试剧集")
                .putExtra(NetworkPlayerActivity.EXTRA_URL, episodeUrl)
                .putExtra(NetworkPlayerActivity.EXTRA_HEADERS, "{}")
            ActivityScenario.launch<NetworkPlayerActivity>(intent).use { scenario ->
                val frame = CountDownLatch(1)
                lateinit var player: Player
                scenario.onActivity { activity ->
                    player = checkNotNull(findPlayerView(activity.window.decorView)?.player)
                    player.addListener(object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) = playbackError.countDown()
                        override fun onRenderedFirstFrame() = frame.countDown()
                    })
                }
                assertTrue("Fixture must reach the player's retry after a network error", playbackError.await(25, TimeUnit.SECONDS))
                assertTrue("Selected episode must render video", frame.await(12, TimeUnit.SECONDS))
                await("播放进度前进") {
                    var advanced = false
                    scenario.onActivity {
                        assertEquals(episodeUrl, player.currentMediaItem?.localConfiguration?.uri.toString())
                        advanced = player.currentPosition >= 500L
                    }
                    advanced
                }
            }
        }
    }

    private fun videoFixture(): ByteArray = instrumentation.context.assets.open("fixture_h264.mp4").use { it.readBytes() }

    private fun findPlayerView(view: View): PlayerView? {
        if (view is PlayerView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findPlayerView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun await(label: String, timeoutMs: Long = 15_000L, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(50L)
        }
        assertTrue(label, condition())
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class MediaServer(private val size: Long, private val firstCut: Int? = null) : AutoCloseable {
        private val socket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val offsets = CopyOnWriteArrayList<Long>()
        val failures = CopyOnWriteArrayList<Throwable>()
        fun url(path: String): String = "http://127.0.0.1:${socket.localPort}/$path"

        fun start(
            temporarilyUnavailable: () -> Boolean = { false },
            writeBody: (OutputStream, Long, Long) -> Unit
        ) = thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                client.use { connection ->
                    runCatching {
                        connection.soTimeout = 5_000
                        val request = connection.getInputStream().bufferedReader()
                        if (request.readLine() == null) return@use
                        val headers = generateSequence { request.readLine()?.takeIf(String::isNotBlank) }.toList()
                        val range = headers.firstOrNull { it.startsWith("Range: bytes=", true) }
                        val offset = range?.substringAfter('=')?.substringBefore('-')?.toLongOrNull() ?: 0L
                        offsets += offset
                        val output = connection.getOutputStream()
                        if (temporarilyUnavailable()) {
                            output.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            return@use
                        }
                        val status = if (offset == 0L) "200 OK" else "206 Partial Content"
                        val contentRange = if (offset == 0L) "" else "Content-Range: bytes $offset-${size - 1}/$size\r\n"
                        output.write("HTTP/1.1 $status\r\nContent-Length: ${size - offset}\r\n${contentRange}Connection: close\r\n\r\n".toByteArray())
                        val count = if (offsets.size == 1 && firstCut != null) firstCut.toLong() else size - offset
                        writeBody(output, offset, count)
                    }.onFailure { failures += it }
                }
            }
        }

        override fun close() = socket.close()
    }
}
