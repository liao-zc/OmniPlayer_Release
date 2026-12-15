package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.magnet.SearchEngineAvailability
import com.omniplayer.magnet.SearchProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class SearchEngineAvailabilityTest {
    @Test fun templateSearchUsesRecentQueryAndAcceptsReachablePage() {
        val fixture = LocalHttpFixture(listOf(200 to "<html><body>search results</body></html>"))
        try {
            val provider = SearchProvider("local", fixture.home, "${fixture.home}search?q=%s")
            val result = SearchEngineAvailability.check(provider, listOf("old SW query"))
            assertEquals(true, result.available)
            assertTrue(fixture.requests.single().contains("q=old+SW+query"))
        } finally {
            fixture.close()
        }
    }

    @Test fun definiteMissingPageIsUnavailable() {
        val fixture = LocalHttpFixture(listOf(404 to "<html><body>missing</body></html>"))
        try {
            val result = SearchEngineAvailability.check(SearchProvider("local", fixture.home), emptyList())
            assertFalse(result.available!!)
        } finally {
            fixture.close()
        }
    }

    @Test fun challengePageStaysUnknownAndDoesNotCauseAutoDisable() {
        val fixture = LocalHttpFixture(listOf(200 to "<html><body>Captcha verification required</body></html>"))
        try {
            val result = SearchEngineAvailability.check(SearchProvider("local", fixture.home), emptyList())
            assertNull(result.available)
        } finally {
            fixture.close()
        }
    }

    @Test fun genericHomeSearchFormSubmitsItsNamedField() {
        val fixture = LocalHttpFixture(
            listOf(
                200 to "<html><form action='/search'><input name='keyword' type='search'></form></html>",
                200 to "<html><body>empty results</body></html>"
            )
        )
        try {
            val result = SearchEngineAvailability.check(SearchProvider("local", fixture.home), listOf("example title"))
            assertEquals(true, result.available)
            assertEquals(2, fixture.requests.size)
            assertTrue(fixture.requests.last().contains("/search?keyword=example+title"))
        } finally {
            fixture.close()
        }
    }

    private class LocalHttpFixture(responses: List<Pair<Int, String>>) : AutoCloseable {
        private val server = ServerSocket(0)
        val home = "http://127.0.0.1:${server.localPort}/"
        val requests = CopyOnWriteArrayList<String>()
        private val worker = thread(isDaemon = true) {
            responses.forEach { (status, body) ->
                server.accept().use { socket -> reply(socket, status, body) }
            }
        }

        private fun reply(socket: Socket, status: Int, body: String) {
            val input = socket.getInputStream().bufferedReader(StandardCharsets.UTF_8)
            val requestLine = input.readLine().orEmpty()
            requests += requestLine
            while (input.readLine()?.isNotEmpty() == true) Unit
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            val reason = if (status == 200) "OK" else "Not Found"
            val headers = "HTTP/1.1 $status $reason\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().apply {
                write(headers.toByteArray(StandardCharsets.UTF_8))
                write(bytes)
                flush()
            }
        }

        override fun close() {
            server.close()
            worker.join(1_000)
        }
    }
}
