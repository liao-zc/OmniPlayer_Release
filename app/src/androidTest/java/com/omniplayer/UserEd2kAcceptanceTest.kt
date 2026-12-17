package com.omniplayer

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.magnet.protocol.ed2k.Ed2kSearchActivity
import com.omniplayer.magnet.protocol.ed2k.Ed2kTransferEngine
import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class UserEd2kAcceptanceTest {
    @Test fun suppliedEd2kLinkDownloadsAndStreamsVideo() {
        val args = InstrumentationRegistry.getArguments()
        val encodedLink = args.getString("ed2kLinkBase64").orEmpty()
        assumeTrue("Supply ed2kLinkBase64 to run this live-source acceptance", encodedLink.isNotBlank())
        val source = String(android.util.Base64.decode(encodedLink, android.util.Base64.DEFAULT), Charsets.UTF_8)
        val link = Ed2kLink.parse(source)
        assertTrue("the supplied eD2K link did not parse", link != null)

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        TorrentTasks.initialize(context)
        val stateFile = File(context.filesDir, "torrent-check.json")
        stateFile.delete()
        val timeoutMs = args.getString("playbackTimeoutMs")?.toLongOrNull()?.coerceIn(30_000L, 5 * 60_000L) ?: 5 * 60_000L
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = JSONObject()
        var renderedFrame = false
        var frameWhileDownloading = false
        var advanced = false
        var initialPosition = -1L
        val scenario = ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java)
            .putExtra("source", source).putExtra("title", link!!.name).putExtra("mode", "play"))
        try {
            while (System.currentTimeMillis() < deadline) {
                last = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                val downloaded = last.optLong("downloaded")
                val total = last.optLong("total")
                if (last.optLong("renderedFrameAt") > 0L && last.optInt("videoHeight") > 0) {
                    renderedFrame = true
                    if (total > 0L && downloaded in 1 until total) frameWhileDownloading = true
                    val position = last.optLong("position")
                    if (initialPosition < 0L) initialPosition = position
                    if (position - initialPosition >= 3_000L) {
                        advanced = true
                        break
                    }
                }
                Thread.sleep(1_000L)
            }
            assertTrue("the supplied eD2K source delivered no data: $last", last.optLong("downloaded") > 0L)
            assertTrue("the supplied eD2K source rendered no video frame: $last", renderedFrame)
            assertTrue("video did not render before download completed: $last", frameWhileDownloading)
            assertTrue("playback did not advance three seconds: $last", advanced)
        } finally {
            link?.let { TorrentTasks.tasks[it.hash]?.let { task -> runCatching { TorrentTasks.pause(task) } } }
            scenario.close()
        }
    }

    @Test fun localEd2kSourceDownloadsAndStreamsVideo() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Local eD2K playback acceptance is opt-in", args.getString("localEd2kAcceptance") == "true")
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = InstrumentationRegistry.getInstrumentation().context.assets.open("ed2k-sample-video.mp4").use { it.readBytes() }
        val hash = "DB27D4FC385BA0B3345FC95722A654D3"
        val ed2kHash = hash.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val partHashes = listOf(
            "1707EB3BE2777FCFC127A855CFFE1138",
            "7FB52BACBF9F6B2BEF72455B113CEEE8"
        ).map { value -> value.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }
        assertTrue("eD2K fixture changed; regenerate its hash set", fixture.size == 10_000_000)
        val peer = LocalEd2kPeer(fixture, ed2kHash, "Open movie sample.mp4", partHashes)
        TorrentTasks.initialize(appContext)
        val source = "ed2k://|file|Open%20movie%20sample.mp4|${fixture.size}|$hash|sources,127.0.0.1:${peer.port}|/"
        val stateFile = File(appContext.filesDir, "torrent-check.json")
        stateFile.delete()
        val playbackTimeoutMs = args.getString("playbackTimeoutMs")?.toLongOrNull()?.coerceIn(10_000L, 2 * 60_000L) ?: 2 * 60_000L
        val deadline = System.currentTimeMillis() + playbackTimeoutMs
        var last = JSONObject()
        var firstFrame = false
        var frameWhileDownloading = false
        var advanced = false
        var firstFramePosition = -1L
        val scenario = ActivityScenario.launch<PlayerActivity>(Intent(appContext, PlayerActivity::class.java)
            .putExtra("source", source).putExtra("title", "Open movie sample.mp4").putExtra("mode", "play"))
        try {
            while (System.currentTimeMillis() < deadline) {
                last = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                val downloaded = last.optLong("downloaded")
                val total = last.optLong("total")
                if (last.optLong("renderedFrameAt") > 0L && last.optInt("videoHeight") > 0 && last.optLong("duration") > 0L) {
                    firstFrame = true
                    if (total > 0L && downloaded in 1 until total) frameWhileDownloading = true
                    val position = last.optLong("position")
                    if (firstFramePosition < 0L) firstFramePosition = position
                    if (position - firstFramePosition >= 3_000L) {
                        advanced = true
                        break
                    }
                }
                Thread.sleep(500L)
            }
            assertTrue("local eD2K source did not deliver video bytes: peer=${peer.diagnostics} $last", last.optLong("downloaded") > 0L)
            assertTrue("local eD2K video did not render a frame: $last", firstFrame)
            assertTrue("video did not render while its file was still downloading: $last", frameWhileDownloading)
            assertTrue("local eD2K playback did not advance three seconds: $last", advanced)
        } finally {
            Ed2kLink.parse(source)?.let { link -> TorrentTasks.tasks[link.hash]?.let { runCatching { TorrentTasks.pause(it) } } }
            scenario.close()
            peer.close()
        }
    }

    @Test fun liveSearchFindsAndPlaysVideoSource() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Live eD2K search acceptance is opt-in", args.getString("liveEd2kSearchAcceptance") == "true")
        val encodedQuery = args.getString("searchQueryBase64").orEmpty()
        val decodedQuery = runCatching {
            String(android.util.Base64.decode(encodedQuery, android.util.Base64.DEFAULT), Charsets.UTF_8)
        }.getOrDefault("")
        val requestedQuery = args.getString("searchQuery").orEmpty().ifBlank { decodedQuery }
        val queries = requestedQuery.takeIf(String::isNotBlank)?.let(::listOf)
            ?: listOf("Big Buck Bunny", "Sintel", "Elephants Dream", "Tears of Steel", "Spring")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        TorrentTasks.initialize(context)
        val diagnostic = File(context.filesDir, "ed2k-live-search-acceptance.json")
        val searchDeadline = System.currentTimeMillis() + 4 * 60_000L
        var snapshot = JSONObject()
        var selected = JSONObject()
        var query = ""
        val searchSummaries = mutableListOf<JSONObject>()
        try {
            for (candidateQuery in queries) {
                if (System.currentTimeMillis() >= searchDeadline) break
                query = candidateQuery
                Ed2kTransferEngine.startSearch(query)
                val perQueryDeadline = minOf(searchDeadline, System.currentTimeMillis() + 45_000L)
                while (System.currentTimeMillis() < perQueryDeadline) {
                    snapshot = runCatching { JSONObject(Ed2kTransferEngine.searchResults()) }.getOrDefault(JSONObject())
                    val rows = snapshot.optJSONArray("results")
                    val normalizedQuery = query.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
                    selected = (0 until (rows?.length() ?: 0))
                        .mapNotNull { rows?.optJSONObject(it) }
                        .firstOrNull { result ->
                            val name = result.optString("name")
                            result.optInt("sources") > 0 &&
                                result.optLong("size") > 0L &&
                                result.optString("link").startsWith("ed2k://|file|", true) &&
                                name.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().contains(normalizedQuery) &&
                                name.substringAfterLast('.', "").lowercase() in setOf("avi", "mkv", "mp4", "mpeg", "mpg", "webm")
                        } ?: JSONObject()
                    diagnostic.writeText(
                        JSONObject()
                            .put("query", query)
                            .put("state", snapshot.optString("state"))
                            .put("resultCount", rows?.length() ?: 0)
                            .put("bootstrap", Ed2kTransferEngine.bootstrapStatus())
                            .put("network", runCatching { JSONObject(Ed2kTransferEngine.networkStatus()) }.getOrDefault(JSONObject()))
                            .put("selected", selected)
                            .put("phase", if (selected.length() == 0) "search" else "playback")
                            .toString()
                    )
                    if (selected.length() > 0 || snapshot.optString("state") != "RUNNING") break
                    Thread.sleep(1_000L)
                }
                searchSummaries += JSONObject()
                    .put("query", query)
                    .put("state", snapshot.optString("state"))
                    .put("resultCount", snapshot.optJSONArray("results")?.length() ?: 0)
                if (selected.length() > 0) break
                runCatching { Ed2kTransferEngine.stopSearch() }
            }
        } finally {
            runCatching { Ed2kTransferEngine.stopSearch() }
        }
        val connectionState = "bootstrap=${Ed2kTransferEngine.bootstrapStatus()}, network=${Ed2kTransferEngine.networkStatus()}"
        assertTrue(
            "eD2K search found no title-matched open-movie video with a source (searches=$searchSummaries); $connectionState",
            selected.length() > 0
        )

        val link = selected.optString("link")
        val hash = Ed2kLink.parse(link)?.hash.orEmpty()
        assertTrue("search result did not contain a valid eD2K file link: $selected", hash.isNotBlank())
        val stateFile = File(context.filesDir, "torrent-check.json")
        val scenario = ActivityScenario.launch<PlayerActivity>(
            Intent(context, PlayerActivity::class.java)
                .putExtra("source", link)
                .putExtra("title", selected.optString("name"))
                .putExtra("mode", "play")
        )
        var last = JSONObject()
        var firstFrame = false
        var advanced = false
        var initialPosition = -1L
        val playbackDeadline = System.currentTimeMillis() + 5 * 60_000L
        try {
            while (System.currentTimeMillis() < playbackDeadline) {
                last = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                if (last.optLong("renderedFrameAt") > 0L && last.optInt("videoHeight") > 0 && last.optLong("duration") > 0L) {
                    firstFrame = true
                    val position = last.optLong("position")
                    if (initialPosition < 0L) initialPosition = position
                    if (position - initialPosition >= 15_000L) {
                        advanced = true
                        break
                    }
                }
                diagnostic.writeText(
                    JSONObject()
                        .put("query", query)
                        .put("selected", selected)
                        .put("phase", "playback")
                        .put("player", last)
                        .toString()
                )
                Thread.sleep(1_000L)
            }
            diagnostic.writeText(
                JSONObject()
                    .put("query", query)
                    .put("selected", selected)
                    .put("firstFrame", firstFrame)
                    .put("advanced", advanced)
                    .put("player", last)
                    .toString()
            )
            assertTrue("selected eD2K source did not download data: $last", last.optLong("downloaded") > 0L)
            assertTrue("selected eD2K source did not render a video frame: $last", firstFrame)
            assertTrue("selected eD2K video playback did not advance 15 seconds: $last", advanced)
        } finally {
            TorrentTasks.tasks[hash]?.let { runCatching { TorrentTasks.pause(it) } }
            scenario.close()
        }
    }

    @Test fun stalledEd2kSearchShowsTimeoutInsteadOfRunningForever() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("eD2K search timeout acceptance is opt-in", args.getString("ed2kSearchTimeoutAcceptance") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        TorrentTasks.initialize(context)
        val bootstrapDeadline = System.currentTimeMillis() + 30_000L
        while (System.currentTimeMillis() < bootstrapDeadline) {
            val network = runCatching { JSONObject(Ed2kTransferEngine.networkStatus()).optJSONObject("dht") }
                .getOrNull()
            if ((network?.optInt("LiveNodes") ?: 0) >= 5) break
            Thread.sleep(500L)
        }
        val query = "timeout-${UUID.randomUUID()}"
        val stateFile = File(context.filesDir, "ed2k-search-check.json")
        val scenario = ActivityScenario.launch<Ed2kSearchActivity>(
            Ed2kSearchActivity.intent(context, query, automatic = true)
        )
        var diagnostic = JSONObject()
        val deadline = System.currentTimeMillis() + 120_000L
        try {
            while (System.currentTimeMillis() < deadline) {
                diagnostic = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                if (diagnostic.optString("error").contains("搜索超时")) break
                Thread.sleep(500L)
            }
            assertTrue("stalled eD2K search did not time out: $diagnostic",
                diagnostic.optString("error").contains("搜索超时"))
        } finally {
            scenario.close()
        }
    }

    @Test fun suppliedEd2kRendersWhileFileIsStillDownloading() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Real eD2K playback acceptance is opt-in", args.getString("realEd2kAcceptance") == "true")
        val source = args.getString("source").orEmpty().ifBlank {
            runCatching { String(android.util.Base64.decode(args.getString("sourceBase64").orEmpty(), android.util.Base64.DEFAULT)) }
                .getOrDefault("")
        }
        assertTrue("acceptance source must be an eD2K file link", source.startsWith("ed2k://|file|", true))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stateFile = File(context.filesDir, "torrent-check.json")
        val timeoutMs = args.getString("timeoutMs")?.toLongOrNull()?.coerceIn(60_000L, 30 * 60_000L) ?: 15 * 60_000L
        val scenario = ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java)
            .putExtra("source", source).putExtra("title", "eD2K acceptance").putExtra("mode", "play"))
        var last = JSONObject()
        var advanced = false
        var initialPosition = -1L
        val deadline = System.currentTimeMillis() + timeoutMs
        try {
            while (System.currentTimeMillis() < deadline) {
                last = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                if (last.optLong("renderedFrameAt") > 0 && last.optInt("videoHeight") > 0 && last.optLong("duration") > 0) {
                    val position = last.optLong("position")
                    if (initialPosition < 0) initialPosition = position
                    if (position - initialPosition >= 15_000L) {
                        advanced = true
                        break
                    }
                }
                Thread.sleep(1_000L)
            }
            last.put("eD2kPlaybackAdvanced", advanced)
            last.put("ed2kNetworkSnapshot", runCatching {
                JSONObject(last.optString("ed2kNetwork"))
            }.getOrDefault(JSONObject()))
            runCatching { stateFile.writeText(last.toString()) }
            assertTrue("eD2K did not produce a video frame and 15 seconds of playback: $last", advanced)
            assertTrue("eD2K playback must begin before the full file is downloaded: $last",
                last.optLong("downloaded") in 0 until last.optLong("total"))
        } finally {
            Ed2kLink.parse(source)?.let { link -> TorrentTasks.tasks[link.hash]?.let { runCatching { TorrentTasks.pause(it) } } }
            scenario.close()
        }
    }
}

private class LocalEd2kPeer(
    private val fileBytes: ByteArray,
    private val fileHash: ByteArray,
    private val fileName: String,
    private val partHashes: List<ByteArray>
) : Closeable {
    private val running = AtomicBoolean(true)
    private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = listener.localPort
    @Volatile private var acceptedConnections = 0
    @Volatile private var receivedPackets = 0
    @Volatile private var lastOpcode = "none"
    val diagnostics: String get() = "accepted=$acceptedConnections packets=$receivedPackets last=$lastOpcode port=$port"
    private val acceptThread = Thread {
        while (running.get()) {
            val socket = runCatching { listener.accept() }.getOrNull() ?: break
            acceptedConnections++
            Thread({ serve(socket) }, "ed2k-test-peer").start()
        }
    }.apply { name = "ed2k-test-peer-accept"; isDaemon = true; start() }

    private fun serve(socket: Socket) {
        socket.use { connection ->
            runCatching {
                connection.tcpNoDelay = true
                connection.soTimeout = 30_000
                val input = DataInputStream(BufferedInputStream(connection.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(connection.getOutputStream()))
                while (running.get() && !connection.isClosed) {
                    val protocol = input.read()
                    if (protocol < 0) break
                    val frameSize = readLittleEndianInt(input)
                    if (frameSize < 1 || frameSize > 4 * 1024 * 1024) break
                    val opcode = input.read()
                    if (opcode < 0) break
                    val body = ByteArray(frameSize - 1)
                    input.readFully(body)
                    receivedPackets++
                    lastOpcode = "%02x:%02x".format(protocol, opcode)
                    when (protocol to opcode) {
                        0xE3 to 0x01 -> send(output, 0xE3, 0x4C, helloAnswer())
                        0xE3 to 0x58 -> send(output, 0xE3, 0x59, fileAnswer())
                        0xE3 to 0x4F -> send(output, 0xE3, 0x50, fileStatus())
                        0xE3 to 0x51 -> send(output, 0xE3, 0x52, hashSetAnswer())
                        0xE3 to 0x54 -> send(output, 0xE3, 0x55, byteArrayOf())
                        0xE3 to 0x47 -> serveRanges(output, body, 4, 4)
                        0xC5 to 0xA3 -> serveRanges(output, body, 8, 8)
                    }
                }
            }
        }
    }

    private fun helloAnswer(): ByteArray = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        .put(ByteArray(16) { 0x5A.toByte() })
        .putInt(0).putShort(0).putInt(0).putInt(0).putShort(0)
        .array()

    private fun fileAnswer(): ByteArray {
        val name = fileName.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(18 + name.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(fileHash).putShort(name.size.toShort()).put(name).array()
    }

    private fun fileStatus(): ByteArray = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
        // eD2K part availability bits are MSB-first.
        .put(fileHash).putShort(partHashes.size.toShort()).put(0xC0.toByte()).array()

    private fun hashSetAnswer(): ByteArray {
        val body = ByteBuffer.allocate(18 + partHashes.size * 16).order(ByteOrder.LITTLE_ENDIAN)
            .put(fileHash).putShort(partHashes.size.toShort())
        partHashes.forEach(body::put)
        return body.array()
    }

    private fun serveRanges(output: DataOutputStream, request: ByteArray, offsetWidth: Int, valueWidth: Int) {
        if (request.size < 16 + offsetWidth * 6) return
        val buffer = ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(16)
        val begins = LongArray(3) { if (valueWidth == 4) buffer.int.toLong() and 0xffffffffL else buffer.long }
        val ends = LongArray(3) { if (valueWidth == 4) buffer.int.toLong() and 0xffffffffL else buffer.long }
        for (index in begins.indices) {
            val start = begins[index]
            val end = ends[index]
            if (end <= start || end > fileBytes.size || start > Int.MAX_VALUE) continue
            Thread.sleep(300L)
            val data = fileBytes.copyOfRange(start.toInt(), end.toInt())
            val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                .put(fileHash)
                .putInt(start.toInt())
                .putInt(end.toInt())
                .array()
            send(output, 0xE3, 0x46, header, data)
        }
    }

    private fun send(output: DataOutputStream, protocol: Int, opcode: Int, body: ByteArray, payload: ByteArray = byteArrayOf()) {
        val size = body.size + payload.size + 1
        output.writeByte(protocol)
        output.writeInt(Integer.reverseBytes(size))
        output.writeByte(opcode)
        output.write(body)
        output.write(payload)
        output.flush()
    }

    private fun readLittleEndianInt(input: DataInputStream): Int = Integer.reverseBytes(input.readInt())

    override fun close() {
        running.set(false)
        runCatching { listener.close() }
        acceptThread.join(1_000L)
    }
}
