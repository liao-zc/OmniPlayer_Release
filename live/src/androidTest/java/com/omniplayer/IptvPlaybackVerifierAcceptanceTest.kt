package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.live.IptvPlaylistRepository
import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvRankedChannelCandidates
import com.omniplayer.live.IptvStore
import com.omniplayer.live.source.IptvPlaybackVerifier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class IptvPlaybackVerifierAcceptanceTest {
    @Test
    fun fullIptvPlaylistUsesNetworkRankingThenActualMedia3Playback() {
        val args = InstrumentationRegistry.getArguments()
        val playlistLocation = args.getString("iptvPlaylistPath").orEmpty()
        assumeTrue("Pass iptvPlaylistPath to run the full IPTV_ALL playback diagnostic", playlistLocation.isNotBlank())
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val playlistText = when {
            playlistLocation.startsWith("http://", true) || playlistLocation.startsWith("https://", true) ->
                IptvPlaylistRepository.fetch(playlistLocation)
            playlistLocation.startsWith("asset:", true) -> instrumentation.context.assets
                .open(playlistLocation.substringAfter(':'))
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            else -> {
                val file = File(playlistLocation)
                assertTrue("IPTV_ALL snapshot not found: $playlistLocation", file.isFile && file.length() > 0L)
                file.readText(Charsets.UTF_8)
            }
        }
        assertTrue("IPTV_ALL subscription returned an empty playlist: $playlistLocation", playlistText.isNotBlank())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val candidates = IptvStore.parseM3u(playlistText, "IPTV_ALL")
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val ranked = runBlocking {
            IptvPlaylistRepository.rankReachableCandidates(candidates) { checked, total ->
                if (checked == total || checked % 250 == 0) {
                    android.util.Log.i("IPTVPlaybackAcceptance", "network $checked/$total")
                }
            }
        }
        val sampleLimit = args.getString("iptvSampleCount")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val sampleStart = args.getString("iptvSampleStart")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val playerGroups = if (sampleLimit > 0) ranked.drop(sampleStart).take(sampleLimit) else ranked
        val networkElapsedMs = android.os.SystemClock.elapsedRealtime() - startedAt
        val report = runBlocking {
            IptvPlaybackVerifier.verify(context, playerGroups, emptyList()) { checked, total ->
                if (checked == total || checked % 50 == 0) {
                    android.util.Log.i("IPTVPlaybackAcceptance", "player $checked/$total")
                }
            }
        }
        val elapsedMs = android.os.SystemClock.elapsedRealtime() - startedAt
        val audioConfirmed = report.confirmed.count { it.hasAudio == true }
        val multiRouteChannels = ranked.count { it.candidates.size > 1 }
        val candidateRoutes = ranked.sumOf { it.candidates.size }
        val maxRoutes = ranked.maxOfOrNull { it.candidates.size } ?: 0
        val summary = "sourceCandidates=${candidates.size};networkChannels=${ranked.size};" +
            "multiRouteChannels=$multiRouteChannels;candidateRoutes=$candidateRoutes;maxRoutes=$maxRoutes;" +
            "playerSampleStart=$sampleStart;playerChannels=${playerGroups.size};" +
            "networkSeconds=${networkElapsedMs / 1000};playerConfirmed=${report.confirmed.size};" +
            "audioOutputStarted=$audioConfirmed;pending=${report.pending.size};" +
            "totalSeconds=${elapsedMs / 1000}"
        android.util.Log.i("IPTVPlaybackAcceptance", summary)
        assertEquals(
            "A reachable route is missing its measured response time",
            candidateRoutes,
            ranked.sumOf { group -> group.candidates.count { it.connectionTimeMs != null } }
        )
        assertTrue(
            "A channel group contains duplicate URLs",
            ranked.all { group -> group.candidates.map { it.url.trim() }.distinct().size == group.candidates.size }
        )
        assertTrue(
            "Reachable routes are not sorted by measured response time",
            ranked.all { group ->
                val responseTimes = group.candidates.mapNotNull { it.connectionTimeMs }
                responseTimes == responseTimes.sorted()
            }
        )
        val normalizedChannelNames = ranked.map { group ->
            group.name.lowercase().filter { it.isLetterOrDigit() || it == '+' }
        }
        assertEquals(
            "A single channel was published as duplicate station rows",
            normalizedChannelNames.size,
            normalizedChannelNames.distinct().size
        )
        if (sampleLimit > 0) {
            val confirmedNames = report.confirmed.map { it.name.lowercase() }.toSet()
            val pendingNames = report.pending.map { it.name.lowercase() }.toSet()
            val rejectedNames = playerGroups.map { it.name }
                .filterNot { it.lowercase() in confirmedNames || it.lowercase() in pendingNames }
            android.util.Log.i("IPTVPlaybackAcceptance", "sample confirmed=$confirmedNames pending=$pendingNames rejected=$rejectedNames")
        }
        args.getString("iptvResultPath")?.takeIf(String::isNotBlank)?.let { output ->
            File(output).writeText(summary, Charsets.UTF_8)
        }

        if (sampleLimit == 0) {
            assertTrue("No source rendered a real video frame: $summary", report.confirmed.isNotEmpty())
            assertTrue("No channel retained an alternative route: $summary", multiRouteChannels > 0)
        }
        assertTrue("Duplicate channel entries survived playback validation", report.confirmed.map { it.name.lowercase() }.distinct().size == report.confirmed.size)
        assertTrue("Playback validation exceeded its selected channel sample", report.confirmed.size + report.pending.size <= playerGroups.size)
    }

    @Test
    fun media3RequiresRenderedFrameAndAdvancingPlaybackAndRetainsTransientFailureAsPending() {
        val proxyBypass = bypassLoopbackHttpProxy()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = instrumentation.context.assets.open("iptv-playback-fixture.mp4").use { it.readBytes() }
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)
        val serverThread = Thread {
            while (running.get()) {
                try {
                    server.accept().use { respond(it, video) }
                } catch (_: Exception) {
                    if (running.get()) throw AssertionError("IPTV fixture server stopped unexpectedly")
                }
            }
        }.apply { isDaemon = true; start() }
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val fixture = channel("Fixture", "$baseUrl/fixture.mp4")
        val mislabeledUrl = "$baseUrl/mislabeled"

        try {
            val mislabeled = runBlocking {
                IptvPlaylistRepository.selectFastestNetworkCandidate(
                    listOf(channel("Mislabeled video", mislabeledUrl))
                ).single()
            }
            assertEquals("video/mp4", mislabeled.streamMimeType)
            val transient = channel("Temporary network error", "$baseUrl/transient")
            val broken = channel("Not a media stream", "$baseUrl/broken").copy(
                hasVideo = false,
                networkMediaConfirmed = true
            )
            val report = runBlocking {
                IptvPlaybackVerifier.verify(
                    context = context,
                    groups = listOf(
                        IptvRankedChannelCandidates(fixture.name, listOf(fixture)),
                        IptvRankedChannelCandidates(mislabeled.name, listOf(mislabeled)),
                        IptvRankedChannelCandidates(transient.name, listOf(transient)),
                        IptvRankedChannelCandidates(broken.name, listOf(broken))
                    ),
                    previous = emptyList(),
                    onProgress = { _, _ -> }
                )
            }

            assertEquals(setOf(fixture.url, mislabeledUrl), report.confirmed.map { it.url }.toSet())
            assertTrue(report.confirmed.all { it.playbackVerified })
            assertTrue(report.confirmed.all { it.hasVideo == true })
            assertTrue(report.confirmed.all { it.hasAudio == true })
            assertEquals(listOf(transient.url), report.pending.map { it.url })
            assertFalse(report.pending.single().playbackVerified)
            assertFalse((report.confirmed + report.pending).any { it.url == broken.url })
        } finally {
            running.set(false)
            server.close()
            serverThread.join(1_000)
            proxyBypass.close()
        }
    }

    @Test
    fun keepsUntestedRoutePendingAfterThreeExplicitlyUnplayableCandidates() {
        val proxyBypass = bypassLoopbackHttpProxy()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = instrumentation.context.assets.open("iptv-playback-fixture.mp4").use { it.readBytes() }
        val lateRouteRequests = AtomicInteger()
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)
        val serverThread = Thread {
            while (running.get()) {
                try {
                    server.accept().use { socket -> respond(socket, video) { path ->
                        if (path.startsWith("/late.mp4")) lateRouteRequests.incrementAndGet()
                    } }
                } catch (_: Exception) {
                    if (running.get()) throw AssertionError("IPTV bounded-route fixture server stopped unexpectedly")
                }
            }
        }.apply { isDaemon = true; start() }
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val candidates = (1..3).map { channel("Bounded", "$baseUrl/broken-$it") } +
            channel("Bounded", "$baseUrl/late.mp4")

        try {
            val report = runBlocking {
                IptvPlaybackVerifier.verify(
                    context = context,
                    groups = listOf(IptvRankedChannelCandidates("Bounded", candidates)),
                    previous = emptyList(),
                    onProgress = { _, _ -> }
                )
            }

            assertTrue(report.confirmed.isEmpty())
            assertEquals(listOf("$baseUrl/late.mp4"), report.pending.map { it.url })
            assertEquals(0, lateRouteRequests.get())
        } finally {
            running.set(false)
            server.close()
            serverThread.join(1_000)
            proxyBypass.close()
        }
    }

    private fun respond(socket: Socket, video: ByteArray, onRequest: (String) -> Unit = {}) {
        socket.soTimeout = 10_000
        val reader = socket.getInputStream().bufferedReader()
        val request = reader.readLine().orEmpty().split(' ').getOrNull(1).orEmpty()
        onRequest(request)
        while (reader.readLine()?.isNotEmpty() == true) Unit

        val status: Int
        val contentType: String
        val body: ByteArray
        when {
            request.startsWith("/fixture.mp4") || request.startsWith("/late.mp4") -> {
                status = 200
                contentType = "video/mp4"
                body = video
            }
            request.startsWith("/mislabeled") -> {
                status = 200
                contentType = "text/plain"
                body = video
            }
            request.startsWith("/transient") -> {
                status = 503
                contentType = "text/plain"
                body = "temporarily unavailable".toByteArray()
            }
            else -> {
                status = 404
                contentType = "text/html"
                body = "<html>not media</html>".toByteArray()
            }
        }
        val reason = if (status == 200) "OK" else if (status == 503) "Service Unavailable" else "Not Found"
        val headers = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: $contentType\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.UTF_8))
            write(body)
            flush()
        }
    }

    private fun channel(name: String, url: String) = IptvChannel(
        name = name,
        url = url,
        group = "Test",
        logo = "",
        id = "$name-$url",
        hasVideo = true
    )

}
