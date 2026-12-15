package com.omniplayer.live

import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvRankedChannelCandidates
import com.omniplayer.live.source.IptvMediaProbe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.ServerSocket
import java.net.SocketException
import java.net.Socket
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.atomic.AtomicInteger

class IptvPlaylistRepositoryTest {
    @Test
    fun probesOneUrlOnceAndAppliesResultToEveryChannelThatUsesIt() {
        val requests = AtomicInteger()
        withServer(
            mapOf("/shared" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3))),
            onRequest = { requests.incrementAndGet() }
        ) { baseUrl ->
            val channels = runBlocking {
                IptvPlaylistRepository.selectFastestNetworkCandidate(
                    listOf(
                        channel("Channel One", "$baseUrl/shared"),
                        channel("Channel Two", "$baseUrl/shared")
                    )
                )
            }

            assertEquals(setOf("Channel One", "Channel Two"), channels.map { it.name }.toSet())
            assertEquals(1, requests.get())
        }
    }

    @Test
    fun rejectsHlsHeaderWithoutAnyMediaOrVariantEntries() = withServer(
        mapOf("/empty.m3u8" to response("#EXTM3U\n#EXT-X-VERSION:3\n"))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Empty HLS", "$baseUrl/empty.m3u8"))
            )
        }

        assertEquals(0, channels.size)
    }

    @Test
    fun acceptsHlsManifestWithUtf8Bom() = withServer(
        mapOf("/bom.m3u8" to response("\uFEFF#EXTM3U\n#EXTINF:4,\nsegment.ts\n"))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("BOM HLS", "$baseUrl/bom.m3u8"))
            )
        }

        assertEquals(1, channels.size)
    }

    @Test
    fun acceptsDashManifestWithXmlDeclaration() = withServer(
        mapOf("/live.mpd" to response("<?xml version=\"1.0\"?><MPD type=\"dynamic\"><Period id=\"live\"/></MPD>"))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("DASH", "$baseUrl/live.mpd"))
            )
        }

        assertEquals(1, channels.size)
        assertEquals("application/dash+xml", channels.single().streamMimeType)
    }

    @Test
    fun retryAllowsSlowButReachableStreamAfterTransientFailure() {
        val requests = AtomicInteger()
        val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), UTF_8))
                        while (reader.readLine()?.isNotEmpty() == true) Unit
                        val attempt = requests.incrementAndGet()
                        if (attempt == 1) {
                            socket.getOutputStream().apply {
                                write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(UTF_8))
                                flush()
                            }
                        } else {
                            Thread.sleep(3_500L)
                            val body = byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)
                            socket.getOutputStream().apply {
                                write("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(UTF_8))
                                write(body)
                                flush()
                            }
                        }
                    }
                } catch (_: SocketException) {
                    if (!server.isClosed) throw AssertionError("Slow IPTV retry server failed")
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val channels = runBlocking {
                IptvPlaylistRepository.selectFastestNetworkCandidate(
                    listOf(channel("Slow but reachable", "http://127.0.0.1:${server.localPort}/live"))
                )
            }

            assertEquals(1, channels.size)
            assertEquals(2, requests.get())
        } finally {
            server.close()
            serverThread.join(1_000L)
        }
    }

    @Test
    fun keepsReachableHlsWithAnUnrecognizedButValidPlaylistLayout() = withServer(
        mapOf(
            "/vendor.m3u8" to response(
                "#EXTM3U\n#EXT-X-VERSION:9\n#EXT-X-TARGETDURATION:2\n" +
                    "#EXT-X-PART-INF:PART-TARGET=0.333\n" +
                    "#EXT-X-SERVER-CONTROL:CAN-BLOCK-RELOAD=YES\n" +
                    "#EXT-X-PART:DURATION=0.333,URI=\"part0.ts\"\n" +
                    "#EXT-X-PRELOAD-HINT:TYPE=PART,URI=\"part1.ts\"\n"
            )
        )
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Vendor HLS", "$baseUrl/vendor.m3u8"))
            )
        }

        assertEquals(1, channels.size)
        assertEquals("application/x-mpegURL", channels.single().streamMimeType)
        assertNull(channels.single().hasVideo)
        assertNull(channels.single().hasAudio)
    }

    @Test
    fun checksHlsManifestReachabilityWithoutFetchingVariantsOrSegments() = withServer(
        mapOf(
            "/master.m3u8" to response(
                "#EXTM3U\n" +
                    "#EXT-X-STREAM-INF:BANDWIDTH=1800000,CODECS=\"avc1.64001f,mp4a.40.2\"\n" +
                    "broken.m3u8\n" +
                    "#EXT-X-STREAM-INF:BANDWIDTH=600000,CODECS=\"avc1.4d401e,mp4a.40.2\"\n" +
                    "working.m3u8\n"
            ),
            "/broken.m3u8" to (404 to ByteArray(0)),
            "/working.m3u8" to response(
                "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:4,\nsegment.m4s\n"
            ),
            "/init.mp4" to (200 to box("moov", "vide")),
            "/segment.m4s" to (200 to box("mdat", "payload"))
        )
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Variant fallback", "$baseUrl/master.m3u8"))
            )
        }

        assertEquals(1, channels.size)
        assertNull(channels.single().hasVideo)
        assertEquals("application/x-mpegURL", channels.single().streamMimeType)
    }

    @Test
    fun retainsEncryptedHlsWithoutDecodingItsSegmentDuringRefresh() = withServer(
        mapOf(
            "/encrypted.m3u8" to response(
                "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:4,\nsegment.ts\n"
            ),
            "/segment.ts" to (200 to ByteArray(188) { 0x13 })
        )
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Encrypted channel", "$baseUrl/encrypted.m3u8"))
            )
        }

        assertEquals(1, channels.size)
        assertNull(channels.single().hasVideo)
    }

    @Test
    fun keepsReachableHlsWithoutCheckingItsSegmentsDuringRefresh() = withServer(
        mapOf(
            "/live.m3u8" to response("#EXTM3U\n#EXTINF:4,\nsegment.ts\n"),
            "/segment.ts" to (503 to ByteArray(0))
        )
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Temporary segment failure", "$baseUrl/live.m3u8"))
            )
        }

        assertEquals(1, channels.size)
        assertEquals("application/x-mpegURL", channels.single().streamMimeType)
        assertNull(channels.single().hasVideo)
    }

    @Test
    fun dropsChannelWhenEverySourceProbeGetsATransientServerFailure() = withServer(
        mapOf("/temporary" to (503 to ByteArray(0)))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Temporary server error", "$baseUrl/temporary"))
            )
        }

        assertEquals(0, channels.size)
    }

    @Test
    fun retriesTransientNetworkFailureOnlyOnce() {
        val requests = AtomicInteger()
        withServer(
            mapOf("/flaky" to (503 to ByteArray(0))),
            onRequest = { requests.incrementAndGet() }
        ) { baseUrl ->
            val channels = runBlocking {
                IptvPlaylistRepository.selectFastestNetworkCandidate(
                    listOf(channel("Temporary failure", "$baseUrl/flaky"))
                )
            }

            assertEquals(0, channels.size)
            assertEquals(2, requests.get())
        }
    }

    @Test
    fun keepsReachableDirectStreamWhenContainerTracksAreNotRecognizedByProbe() = withServer(
        mapOf("/stream" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Unrecognized stream", "$baseUrl/stream"))
            )
        }

        assertEquals(1, channels.size)
        assertNull(channels.single().hasVideo)
    }

    @Test
    fun infersTransportStreamMimeTypeInsteadOfTrustingPlainTextResponse() = withServer(
        mapOf("/channel" to (200 to transportStreamPrefix()))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Mislabeled TS", "$baseUrl/channel"))
            )
        }

        assertEquals(1, channels.size)
        assertEquals("video/mp2t", channels.single().streamMimeType)
    }

    @Test
    fun selectedFastestChannelKeepsRankedAlternativesForPlayerFailover() {
        val primary = channel("Channel", "https://example.test/primary")
            .copy(streamMimeType = "video/mp2t", connectionTimeMs = 12)
        val backup = channel("Channel", "https://example.test/backup.m3u8")
            .copy(streamMimeType = "application/x-mpegURL", connectionTimeMs = 28)

        val selected = IptvPlaylistRepository.selectFastestFromRanked(
            listOf(IptvRankedChannelCandidates("channel", listOf(primary, backup)))
        ).single()

        assertEquals(primary.url, selected.url)
        assertEquals(1, selected.alternateStreams.size)
        assertEquals(backup.url, selected.alternateStreams.single().url)
        assertEquals("application/x-mpegURL", selected.alternateStreams.single().mimeType)
        assertEquals(12L, selected.connectionTimeMs)
        assertEquals(28L, selected.alternateStreams.single().connectionTimeMs)
    }

    @Test
    fun missingCanonicalLogoFallsBackToAnotherLineInTheSameChannelGroup() {
        val candidates = listOf(
            channel("CCTV1", "https://example.test/primary"),
            channel("CCTV1", "https://example.test/backup").copy(logo = "https://logos.example/cctv1.png")
        )

        assertEquals("https://logos.example/cctv1.png", preferredChannelLogo(candidates))
    }

    @Test
    fun outputsUniqueChannelWithOnlyReachableLinesAndConnectionTimes() = withServer(
        mapOf(
            "/line-a" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)),
            "/line-b" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 4, 5, 6)),
            "/offline" to (404 to ByteArray(0))
        )
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(
                    channel("CCTV1", "$baseUrl/line-a"),
                    channel("CCTV1", "$baseUrl/line-b"),
                    channel("CCTV1", "$baseUrl/offline")
                )
            )
        }

        assertEquals(1, channels.size)
        val channel = channels.single()
        val lineTimes = listOf(channel.connectionTimeMs) + channel.alternateStreams.map { it.connectionTimeMs }
        assertEquals(2, lineTimes.size)
        assertEquals(true, lineTimes.all { it != null })
        assertEquals(true, lineTimes.filterNotNull().zipWithNext().all { (first, second) -> first <= second })
        assertEquals(2, (listOf(channel.url) + channel.alternateStreams.map { it.url }).distinct().size)
        assertEquals("CCTV1", channel.name)
    }

    @Test
    fun checksHealthySourcesAfterSeveralTransientFailuresFromSameHost() {
        val routes = buildMap {
            repeat(8) { put("/temporary-$it", 503 to ByteArray(0)) }
            repeat(4) { put("/working-$it", 200 to byteArrayOf(0x46, 0x4C, 0x56, it.toByte(), 1)) }
        }
        val requestedPaths = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        withServer(routes, onRequest = requestedPaths::add) { baseUrl ->
            val candidates = (0 until 8).map { channel("Shared channel", "$baseUrl/temporary-$it") } +
                (0 until 4).map { channel("Shared channel", "$baseUrl/working-$it") }

            val selected = runBlocking {
                IptvPlaylistRepository.selectFastestNetworkCandidate(candidates)
            }

            assertEquals(1, selected.size)
            assertEquals(4, selected.single().alternateStreams.size + 1)
            assertEquals((0 until 8).map { "/temporary-$it" }.toSet() + (0 until 4).map { "/working-$it" }.toSet(), requestedPaths)
        }
    }

    @Test
    fun mergesNamesThatDifferOnlyByCommonSeparatorsIntoOneChannel() = withServer(
        mapOf(
            "/line-a" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)),
            "/line-b" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 4, 5, 6))
        )
    ) { baseUrl ->
        val selected = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(
                    channel("CCTV-1", "$baseUrl/line-a"),
                    channel("CCTV 1", "$baseUrl/line-b")
                )
            )
        }

        assertEquals(1, selected.size)
        assertEquals(1, selected.single().alternateStreams.size)
        assertEquals("CCTV-1", selected.single().name)
    }

    @Test
    fun mergesLineNamesByTvgIdBeforeDisplayName() = withServer(
        mapOf(
            "/line-a" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)),
            "/line-b" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 4, 5, 6))
        )
    ) { baseUrl ->
        val selected = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(
                    channel("CCTV1", "$baseUrl/line-a", "CCTV-1"),
                    channel("\u4e2d\u592e\u4e00\u5957", "$baseUrl/line-b", "CCTV-1")
                )
            )
        }

        assertEquals(1, selected.size)
        assertEquals(1, selected.single().alternateStreams.size)
        assertEquals("CCTV1", selected.single().id)
    }

    @Test
    fun mergesSameDisplayNameWhenDifferentTvgIdsAreUsed() = withServer(
        mapOf(
            "/line-a" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)),
            "/line-b" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 4, 5, 6))
        )
    ) { baseUrl ->
        val selected = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(
                    channel("CCTV-1", "$baseUrl/line-a", legacyId = "cctv-one", id = "candidate-a"),
                    channel("CCTV-1", "$baseUrl/line-b", legacyId = "CCTV_1", id = "candidate-b")
                )
            )
        }

        assertEquals(1, selected.size)
        assertEquals(1, selected.single().alternateStreams.size)
        assertEquals("candidate-a", selected.single().id)
    }

    @Test
    fun normalizesUnicodePunctuationWhenTvgIdIsMissing() = withServer(
        mapOf(
            "/line-a" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)),
            "/line-b" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 4, 5, 6))
        )
    ) { baseUrl ->
        val selected = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(
                    channel("CCTV-1", "$baseUrl/line-a"),
                    channel("CCTV\uff1a1", "$baseUrl/line-b")
                )
            )
        }

        assertEquals(1, selected.size)
        assertEquals(1, selected.single().alternateStreams.size)
    }

    @Test
    fun keepsCctvPlusSeparateFromCctvFive() = withServer(
        mapOf(
            "/cctv5" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)),
            "/cctv5plus" to (200 to byteArrayOf(0x46, 0x4C, 0x56, 4, 5, 6))
        )
    ) { baseUrl ->
        val selected = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(
                    channel("CCTV-5", "$baseUrl/cctv5"),
                    channel("CCTV5+", "$baseUrl/cctv5plus")
                )
            )
        }

        assertEquals(setOf("CCTV-5", "CCTV5+"), selected.map { it.name }.toSet())
        assertEquals(0, selected.sumOf { it.alternateStreams.size })
    }

    @Test
    fun keepsLongOpaqueBinaryStreamAsUnconfirmedCandidate() = withServer(
        mapOf("/opaque" to (200 to ByteArray(1024) { (it % 251).toByte() }))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Opaque stream", "$baseUrl/opaque"))
            )
        }

        assertEquals(1, channels.size)
        assertNull(channels.single().hasVideo)
    }

    @Test
    fun rejectsSuccessfulHttpResponseThatIsAnHtmlLoginPage() = withServer(
        mapOf("/login" to response("<html><title>Sign in</title></html>"))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Reachable endpoint", "$baseUrl/login"))
            )
        }

        assertEquals(0, channels.size)
    }

    @Test
    fun dropsForbiddenChannelAfterRetryingWithoutRange() = withServer(
        mapOf("/forbidden" to (403 to "forbidden".toByteArray(UTF_8)))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Forbidden", "$baseUrl/forbidden"))
            )
        }

        assertEquals(0, channels.size)
    }

    @Test
    fun removesChannelWhenEveryCandidateReturnsDefinitiveNotFound() = withServer(
        mapOf("/missing" to (404 to ByteArray(0)))
    ) { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Missing channel", "$baseUrl/missing"))
            )
        }

        assertEquals(0, channels.size)
    }

    @Test
    fun retriesWithoutRangeWhenServerRejectsRangeRequests() = withRangeUnsupportedServer { baseUrl ->
        val channels = runBlocking {
            IptvPlaylistRepository.selectFastestNetworkCandidate(
                listOf(channel("Range unsupported", "$baseUrl/stream"))
            )
        }

        assertEquals(1, channels.size)
        assertNull(channels.single().hasVideo)
    }

    private fun channel(name: String, url: String, legacyId: String = "", id: String = name) = IptvChannel(
        name = name,
        url = url,
        group = "Test",
        logo = "",
        id = id,
        legacyId = legacyId
    )

    private fun response(text: String): Pair<Int, ByteArray> = 200 to text.toByteArray(UTF_8)

    private fun box(type: String, payload: String): ByteArray =
        byteArrayOf(0, 0, 0, 8) + type.toByteArray(UTF_8) + payload.toByteArray(UTF_8)

    private fun transportStreamPrefix() = ByteArray(188 * 4) { 0x2A }.apply {
        repeat(4) { packet ->
            val offset = packet * 188
            this[offset] = 0x47
            this[offset + 1] = 0x00
            this[offset + 2] = (packet + 1).toByte()
            this[offset + 3] = 0x10
        }
    }

    private fun <T> withServer(
        routes: Map<String, Pair<Int, ByteArray>>,
        onRequest: (String) -> Unit = {},
        block: (String) -> T
    ): T {
        val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        respond(socket, routes, onRequest)
                    }
                } catch (failure: SocketException) {
                    if (!server.isClosed) throw failure
                }
            }
        }.apply { isDaemon = true; start() }
        return try {
            block("http://127.0.0.1:${server.localPort}")
        } finally {
            server.close()
            serverThread.join(1_000)
        }
    }

    private fun <T> withRangeUnsupportedServer(block: (String) -> T): T {
        val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        val body = byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)
        val serverThread = Thread {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), UTF_8))
                        val headers = mutableListOf<String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            headers += line
                        }
                        val rejectedRange = headers.any { it.startsWith("Range:", ignoreCase = true) }
                        val status = if (rejectedRange) 403 else 200
                        val responseBody = if (rejectedRange) ByteArray(0) else body
                        val reason = if (rejectedRange) "Forbidden" else "OK"
                        val response = "HTTP/1.1 $status $reason\r\n" +
                            "Content-Type: application/octet-stream\r\n" +
                            "Content-Length: ${responseBody.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        socket.getOutputStream().apply {
                            write(response.toByteArray(UTF_8))
                            write(responseBody)
                            flush()
                        }
                    }
                } catch (failure: SocketException) {
                    if (!server.isClosed) throw failure
                }
            }
        }.apply { isDaemon = true; start() }
        return try {
            block("http://127.0.0.1:${server.localPort}")
        } finally {
            server.close()
            serverThread.join(1_000)
        }
    }

    private fun respond(
        socket: Socket,
        routes: Map<String, Pair<Int, ByteArray>>,
        onRequest: (String) -> Unit
    ) {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), UTF_8))
        val requestPath = reader.readLine()?.split(' ')?.getOrNull(1)?.substringBefore('?')
        requestPath?.let(onRequest)
        while (reader.readLine()?.isNotEmpty() == true) Unit
        val (status, body) = routes[requestPath] ?: (404 to ByteArray(0))
        val reason = when (status) {
            200 -> "OK"
            503 -> "Service Unavailable"
            else -> "Not Found"
        }
        val contentType = if (IptvMediaProbe.isTransportStream(body)) "text/plain" else "application/octet-stream"
        val headers = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(headers.toByteArray(UTF_8))
            write(body)
            flush()
        }
    }
}
