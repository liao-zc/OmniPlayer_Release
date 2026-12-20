package com.omniplayer

import android.net.Uri
import android.media.MediaMetadataRetriever
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ActivityScenario
import androidx.media3.common.util.UnstableApi
import com.omniplayer.network.NetworkDownloadTask
import com.omniplayer.network.NetworkDownloads
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.model.NetworkVideo
import com.omniplayer.media.AdaptiveMediaDownload
import com.omniplayer.media.MediaDownloadRecord
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@UnstableApi
class NetworkAdaptiveExportTest {
    @Test fun completedAdaptiveDownloadSwitchesPlayerToLocalFileAtCurrentPosition() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val segment = instrumentation.context.assets.open("adaptive-sample.ts").use { it.readBytes() }
        val playlist = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:3
            #EXT-X-MEDIA-SEQUENCE:0
            #EXTINF:3.0,
            segment.ts
            #EXT-X-ENDLIST
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val server = HlsFixtureServer(mapOf("movie.m3u8" to playlist, "segment.ts" to segment)).also(HlsFixtureServer::start)
        val url = "http://127.0.0.1:${server.port}/movie.m3u8"
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, url)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, "adaptive transition fixture")
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        var taskId = ""
        try {
            val deadline = System.currentTimeMillis() + 15_000L
            var player: ExoPlayer? = null
            var frameRendered = false
            while (System.currentTimeMillis() < deadline && !frameRendered) {
                scenario.onActivity { activity ->
                    val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                    player = field.get(activity) as? ExoPlayer
                    frameRendered = player?.videoSize?.width?.let { it > 0 } == true
                }
                Thread.sleep(100L)
            }
            assertNotNull("Native player did not start", player)
            var playbackPosition = 0L
            scenario.onActivity { activity ->
                val activePlayer = checkNotNull(player)
                if (frameRendered) {
                    activePlayer.pause()
                    playbackPosition = activePlayer.currentPosition.coerceAtLeast(500L)
                    activePlayer.seekTo(playbackPosition)
                }
            }
            assertTrue("Fixture video produced a frame", frameRendered)

            taskId = NetworkDownloads.enqueue(
                context,
                NetworkVideo(id = "adaptive-transition", title = "adaptive transition fixture", url = url, mediaUrl = url),
                siteName = "local-fixture"
            )
            val completionDeadline = System.currentTimeMillis() + 60_000L
            var completedTask: NetworkDownloadTask? = null
            while (System.currentTimeMillis() < completionDeadline) {
                completedTask = NetworkDownloads.list(context).firstOrNull { it.id == taskId }
                if (completedTask?.status == "completed") break
                Thread.sleep(200L)
            }
            val downloaded = checkNotNull(completedTask?.takeIf { it.status == "completed" }) {
                "Adaptive task did not complete: ${completedTask?.status}"
            }
            assertTrue("Adaptive export points to a local file", !downloaded.path.startsWith("network-cache://"))

            val switchDeadline = System.currentTimeMillis() + 10_000L
            var switchedUri = ""
            var resumedPosition = 0L
            while (System.currentTimeMillis() < switchDeadline) {
                scenario.onActivity { activity ->
                    val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                    val active = field.get(activity) as? ExoPlayer
                    switchedUri = active?.currentMediaItem?.localConfiguration?.uri?.toString().orEmpty()
                    resumedPosition = active?.currentPosition ?: 0L
                }
                if (switchedUri == downloaded.path) break
                Thread.sleep(100L)
            }
            assertEquals("Player switched to completed local export", downloaded.path, switchedUri)
            assertTrue("Playback position survives source replacement", kotlin.math.abs(resumedPosition - playbackPosition) < 1_500L)
        } finally {
            scenario.close()
            server.close()
            if (taskId.isNotBlank()) NetworkDownloads.delete(context, taskId)
        }
    }

    @Test fun completedHlsCacheAssemblesIntoPlayableVideoFile() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val id = UUID.randomUUID().toString()
        val root = File(context.cacheDir, "adaptive-export-test-$id").apply { check(mkdirs()) }
        val segment = instrumentation.context.assets.open("adaptive-sample.ts").use { it.readBytes() }
        val playlist = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:3
            #EXT-X-MEDIA-SEQUENCE:0
            #EXTINF:3.0,
            segment.ts
            #EXT-X-ENDLIST
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val server = HlsFixtureServer(mapOf("movie.m3u8" to playlist, "segment.ts" to segment)).also(HlsFixtureServer::start)
        val task = MediaDownloadRecord(
            id = id,
            title = "adaptive fixture",
            url = "http://127.0.0.1:${server.port}/movie.m3u8",
            path = "media-cache://$id",
            siteName = "local-fixture",
            createdAt = System.currentTimeMillis(),
            rootPath = root.absolutePath,
            featureId = "network"
        )

        try {
            runCatching { AdaptiveMediaDownload.download(context, task) { _, _, _ -> } }
                .getOrElse { throw AssertionError("HLS fixture requests: ${server.requests}", it) }
            assertTrue("HLS segments were saved in the adaptive cache", AdaptiveMediaDownload.cachedBytes(context, id, root.absolutePath, "network") > 0L)

            val outputPath = AdaptiveMediaDownload.exportMedia(context, task)
            val output = File(outputPath)
            assertTrue("Assembled video exists and contains data", output.isFile && output.length() > 0L)
            assertTrue("MPEG-TS streams use a playable transport-stream container", output.extension == "ts")

            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.fromFile(output))
                assertNotNull("Assembled video decodes a video frame", retriever.getFrameAtTime(0L))
            } finally {
                retriever.release()
            }
        } finally {
            server.close()
            AdaptiveMediaDownload.release(id, "network")
            runCatching { AdaptiveMediaDownload.delete(context, id, root.absolutePath, "network") }
            root.deleteRecursively()
        }
    }

    @Test fun completedDashCacheExportsPlayableMp4() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val id = UUID.randomUUID().toString()
        val root = File(context.cacheDir, "adaptive-export-test-$id").apply { check(mkdirs()) }
        val assetNames = listOf(
            "adaptive-sample.mpd", "dash-init-0.mp4", "dash-init-1.mp4",
            "dash-chunk-0-00001.m4s", "dash-chunk-0-00002.m4s",
            "dash-chunk-1-00001.m4s", "dash-chunk-1-00002.m4s", "dash-chunk-1-00003.m4s"
        )
        val resources = assetNames.associateWith { name -> instrumentation.context.assets.open(name).use { it.readBytes() } }
        val server = HlsFixtureServer(resources).also(HlsFixtureServer::start)
        val task = MediaDownloadRecord(
            id = id,
            title = "adaptive dash fixture",
            url = "http://127.0.0.1:${server.port}/adaptive-sample.mpd",
            path = "media-cache://$id",
            siteName = "local-fixture",
            createdAt = System.currentTimeMillis(),
            rootPath = root.absolutePath,
            featureId = "network"
        )

        try {
            runCatching { AdaptiveMediaDownload.download(context, task) { _, _, _ -> } }
                .getOrElse { throw AssertionError("DASH fixture requests: ${server.requests}", it) }
            assertTrue("DASH fragments were saved in the adaptive cache", AdaptiveMediaDownload.cachedBytes(context, id, root.absolutePath, "network") > 0L)
            val outputPath = AdaptiveMediaDownload.exportMedia(context, task)
            val output = File(outputPath)
            assertTrue("Exported MP4 exists and contains data", output.isFile && output.length() > 0L)
            assertTrue("DASH output is an MP4 container", output.extension == "mp4")
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.fromFile(output))
                assertNotNull("Exported DASH MP4 decodes a video frame", retriever.getFrameAtTime(0L))
            } finally {
                retriever.release()
            }
        } finally {
            server.close()
            AdaptiveMediaDownload.release(id, "network")
            runCatching { AdaptiveMediaDownload.delete(context, id, root.absolutePath, "network") }
            root.deleteRecursively()
        }
    }

    private class HlsFixtureServer(
        private val resources: Map<String, ByteArray>
    ) : AutoCloseable {
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        private val socket = ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        private var worker: Thread? = null
        val port: Int get() = socket.localPort

        fun start() {
            worker = Thread {
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    client.use { connection ->
                        connection.soTimeout = 5_000
                        val request = BufferedReader(InputStreamReader(connection.getInputStream(), Charsets.US_ASCII))
                        val path = request.readLine()?.split(' ')?.getOrNull(1).orEmpty()
                        requests += path
                        while (request.readLine()?.isNotEmpty() == true) Unit
                        val body = resources[path.removePrefix("/")] ?: ByteArray(0)
                        val contentType = when {
                            path.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
                            path.endsWith(".mpd") -> "application/dash+xml"
                            path.endsWith(".mp4") -> "video/mp4"
                            path.endsWith(".m4s") -> "video/iso.segment"
                            else -> "video/mp2t"
                        }
                        val status = if (resources.containsKey(path.removePrefix("/"))) "200 OK" else "404 Not Found"
                        val output = connection.getOutputStream()
                        output.write("HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        output.write(body)
                        output.flush()
                    }
                }
            }.apply { name = "hls-export-fixture"; isDaemon = true; start() }
        }

        override fun close() {
            socket.close()
            worker?.join(1_000L)
        }
    }
}
