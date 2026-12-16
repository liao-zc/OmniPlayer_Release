package com.omniplayer.live.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

class IptvConnectionProbeTest {
    @Test
    fun retriesWithoutRangeAndUsesPlayerUserAgentWhenServerRejectsRange() = withServer { requests, url ->
        val result = IptvConnectionProbe.probe(url)

        assertEquals(200, result.statusCode)
        assertEquals(2, requests.size)
        assertTrue(requests[0].any { it.equals("Range: bytes=0-0", ignoreCase = true) })
        assertTrue(requests[1].none { it.startsWith("Range:", ignoreCase = true) })
        assertTrue(requests.all { headers ->
            headers.any { it.startsWith("User-Agent: Mozilla/5.0 (Linux; Android 13)", ignoreCase = true) }
        })
    }

    private fun withServer(block: (List<List<String>>, String) -> Unit) {
        val requests = CopyOnWriteArrayList<List<String>>()
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val worker = Thread {
            repeat(2) {
                server.accept().use { socket ->
                    val headers = readHeaders(socket)
                    requests += headers
                    val ranged = headers.any { it.equals("Range: bytes=0-0", ignoreCase = true) }
                    respond(socket, if (ranged) 403 else 200, if (ranged) "" else "ok")
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            block(requests, "http://127.0.0.1:${server.localPort}/stream")
            worker.join(1_000)
        } finally {
            server.close()
            worker.join(1_000)
        }
    }

    private fun readHeaders(socket: Socket): List<String> {
        val reader = socket.getInputStream().bufferedReader()
        return buildList {
            add(reader.readLine().orEmpty())
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                add(line)
            }
        }
    }

    private fun respond(socket: Socket, status: Int, body: String) {
        val phrase = if (status == 200) "OK" else "Forbidden"
        val bytes = body.toByteArray()
        val response = "HTTP/1.1 $status $phrase\r\n" +
            "Content-Type: application/octet-stream\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(response.toByteArray())
            write(bytes)
            flush()
        }
    }
}
