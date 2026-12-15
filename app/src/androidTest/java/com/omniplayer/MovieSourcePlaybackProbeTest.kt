package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.movie.MovieCatalog
import com.omniplayer.movie.MovieSource
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class MovieSourcePlaybackProbeTest {
    @Test fun sourceRefreshFindsFourthPlayableRouteAndRejectsHtmlPage() {
        val fixture = LocalSourceFixture()
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val good = MovieCatalog.checkSource(fixture.source("good"), context)
            assertEquals("$good; ${fixture.requests}", true, good.available)
            val html = MovieCatalog.checkSource(fixture.source("html"), context)
            assertEquals("$html; ${fixture.requests}", false, html.available)
            val broken = MovieCatalog.checkSource(fixture.source("broken"), context)
            assertEquals("$broken; ${fixture.requests}", false, broken.available)
            val temporary = MovieCatalog.checkSource(fixture.source("temporary"), context)
            assertEquals("$temporary; ${fixture.requests}", null, temporary.available)
        } finally {
            fixture.close()
        }
    }

    private class LocalSourceFixture : AutoCloseable {
        private val server = ServerSocket(0)
        private val running = AtomicBoolean(true)
        private val port = server.localPort
        val requests = CopyOnWriteArrayList<String>()
        private val worker = Thread {
            while (running.get()) runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                    val request = reader.readLine().orEmpty()
                    requests += request
                    while (reader.readLine().orEmpty().isNotEmpty()) Unit
                    val status: Int
                    val contentType: String
                    val body: String
                    val mode = request.substringAfter("GET /").substringBefore('/')
                    when {
                        request.contains("/config") -> {
                            status = 200
                            contentType = "application/json; charset=utf-8"
                            body = """{"sites":[{"name":"Fixture","api":"http://127.0.0.1:$port/$mode/vod","type":1}]}"""
                        }
                        request.contains("/vod") -> {
                            status = 200
                            contentType = "application/json; charset=utf-8"
                            val deadRoutes = (1..3).joinToString("#") { "Dead $it\$http://127.0.0.1:$port/$mode/dead$it.mp4" }
                            val route = "$deadRoutes#Playable\$http://127.0.0.1:$port/$mode.m3u8"
                            body = """{"list":[{"vod_id":"1","vod_name":"Fixture video","vod_play_from":"Direct","vod_play_url":${org.json.JSONObject.quote(route)}}]}"""
                        }
                        request.contains("/good/segment.ts") -> {
                            status = 200
                            contentType = "video/mp2t"
                            body = String(ByteArray(376).apply { this[0] = 0x47; this[188] = 0x47 }, StandardCharsets.ISO_8859_1)
                        }
                        request.contains(".m3u8") -> {
                            val routePath = request.substringAfter("GET ").substringBefore(' ')
                            when {
                                routePath.contains("/good.m3u8") -> {
                                    status = 200
                                    contentType = "application/vnd.apple.mpegurl"
                                    body = "#EXTM3U\n#EXTINF:5,\n/good/segment.ts\n#EXT-X-ENDLIST"
                                }
                                routePath.contains("/broken.m3u8") -> {
                                    status = 200
                                    contentType = "application/vnd.apple.mpegurl"
                                    body = "#EXTM3U\n#EXTINF:5,\n/broken/segment.ts\n#EXT-X-ENDLIST"
                                }
                                routePath.contains("/html.m3u8") -> {
                                    status = 200
                                    contentType = "text/html"
                                    body = "<html><body>verification page</body></html>"
                                }
                                else -> {
                                    status = 503
                                    contentType = "text/plain"
                                    body = "temporarily unavailable"
                                }
                            }
                        }
                        else -> {
                            status = 404
                            contentType = "text/plain"
                            body = "missing"
                        }
                    }
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 $status ${if (status == 200) "OK" else "Unavailable"}\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        fun source(mode: String) = MovieSource("fixture-$mode", "Fixture", "http://127.0.0.1:$port/$mode/config")

        override fun close() {
            running.set(false)
            server.close()
            worker.join(1_000)
        }
    }
}
