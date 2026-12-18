package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.live.IptvPlaylistRepository
import com.omniplayer.live.model.IptvChannel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class IptvPlaylistRepositoryNetworkTest {
    @Test
    fun checksSharedUrlOnceAndKeepsEveryChannel() {
        val proxyBypass = bypassLoopbackHttpProxy()
        val requests = AtomicInteger()
        val server = ServerSocket(0)
        val serverThread = Thread {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        requests.incrementAndGet()
                        respondWithFlv(socket)
                    }
                } catch (_: Exception) {
                    if (!server.isClosed) throw AssertionError("Local IPTV probe server failed")
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val url = "http://127.0.0.1:${server.localPort}/shared"
            val channels = runBlocking {
                IptvPlaylistRepository.selectFastestNetworkCandidate(
                    listOf(channel("Channel One", url), channel("Channel Two", url))
                )
            }

            assertEquals(setOf("Channel One", "Channel Two"), channels.map { it.name }.toSet())
            assertEquals(setOf(false), channels.map { it.networkMediaConfirmed }.toSet())
            assertEquals(1, requests.get())
        } finally {
            server.close()
            serverThread.join(1_000)
            proxyBypass.close()
        }
    }

    @Test
    fun identifiesMislabeledTransportStreamOnAndroid() {
        val proxyBypass = bypassLoopbackHttpProxy()
        val server = ServerSocket(0)
        val serverThread = Thread {
            while (!server.isClosed) {
                try {
                    server.accept().use(::respondWithMislabeledTransportStream)
                } catch (_: Exception) {
                    if (!server.isClosed) throw AssertionError("Local IPTV MIME fixture failed")
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val result = runBlocking {
                IptvPlaylistRepository.selectFastestNetworkCandidate(
                    listOf(channel("Mislabeled TS", "http://127.0.0.1:${server.localPort}/live"))
                )
            }

            assertEquals(1, result.size)
            assertEquals("video/mp2t", result.single().streamMimeType)
        } finally {
            server.close()
            serverThread.join(1_000)
            proxyBypass.close()
        }
    }

    private fun channel(name: String, url: String) = IptvChannel(
        name = name,
        url = url,
        group = "Test",
        logo = "",
        id = name
    )

    private fun respondWithFlv(socket: Socket) {
        val input = socket.getInputStream().bufferedReader()
        while (input.readLine()?.isNotEmpty() == true) Unit
        val body = byteArrayOf(0x46, 0x4C, 0x56, 1, 2, 3)
        val headers = "HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\n" +
            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.UTF_8))
            write(body)
            flush()
        }
    }

    private fun respondWithMislabeledTransportStream(socket: Socket) {
        val input = socket.getInputStream().bufferedReader()
        while (input.readLine()?.isNotEmpty() == true) Unit
        val body = ByteArray(188 * 4) { 0x2A }.apply {
            repeat(4) { packet ->
                val offset = packet * 188
                this[offset] = 0x47
                this[offset + 1] = 0x00
                this[offset + 2] = (packet + 1).toByte()
                this[offset + 3] = 0x10
            }
        }
        val headers = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n" +
            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.UTF_8))
            write(body)
            flush()
        }
    }
}
