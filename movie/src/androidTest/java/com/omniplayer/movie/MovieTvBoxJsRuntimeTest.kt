package com.omniplayer.movie

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.movie.MovieCatalog
import com.omniplayer.movie.MovieSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class MovieTvBoxJsRuntimeTest {
    @Test fun typeThreeDrpyRuleSearchDetailAndEpisodesRunInsideMovieFeature() {
        FixtureServer().use { server ->
            val source = MovieSource("fixture", "本地 TVBox JS", server.configUrl)
            val providers = MovieCatalog.providers(source)
            assertEquals(1, providers.size)
            assertEquals(3, providers.single().type)

            val result = MovieCatalog.fetch(source, "蜘蛛侠").single()
            assertEquals("蜘蛛侠：JS 本地验收", result.title)

            val detail = MovieCatalog.details(result)
            assertEquals("正片", MovieCatalog.episodes(detail).single().second.substringBefore('|'))
            assertEquals("https://media.fixture.test/movie.m3u8", MovieCatalog.episodes(detail).single().second.substringAfter('|'))
        }
    }

    @Test fun failedProviderShowsReadableSourceDiagnosis() {
        val serverSocket = ServerSocket(0)
        val accepting = AtomicBoolean(true)
        val configUrl = "http://127.0.0.1:${serverSocket.localPort}/config.json"
        val server = Thread {
            while (accepting.get()) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: return@Thread
                client.use { connection ->
                    val reader = connection.getInputStream().bufferedReader()
                    val request = reader.readLine().orEmpty()
                    while (reader.readLine()?.isNotEmpty() == true) Unit
                    val path = request.split(' ').getOrNull(1).orEmpty()
                    val isConfig = path.startsWith("/config.json")
                    val body = if (isConfig) {
                        """{"sites":[{"key":"broken","name":"本地失败源","type":1,"api":"/api.php"}]}"""
                    } else "{}"
                    val status = if (isConfig) "200 OK" else "503 Service Unavailable"
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    connection.getOutputStream().apply {
                        write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val error = runCatching {
                MovieCatalog.fetch(MovieSource("broken-fixture", "本地配置", configUrl), "蜘蛛侠")
            }.exceptionOrNull()
            assertNotNull("The failing provider must return an error", error)
            val message = error!!.message.orEmpty()
            assertTrue(message, message.contains("本地失败源"))
            assertTrue(message, message.contains("HTTP 503"))
            assertFalse(message, message.contains("ProviderFailure"))
        } finally {
            accepting.set(false)
            serverSocket.close()
            server.join(1_000)
        }
    }

    private class FixtureServer : AutoCloseable {
        private val socket = ServerSocket(0)
        private val running = AtomicBoolean(true)
        val configUrl = "http://127.0.0.1:${socket.localPort}/config.json"
        private val worker = Thread(::serve, "movie-tvbox-js-fixture").apply { isDaemon = true; start() }

        private fun serve() {
            while (running.get()) {
                val client = runCatching { socket.accept() }.getOrNull() ?: return
                client.use { answer(it) }
            }
        }

        private fun answer(client: Socket) {
            val reader = client.getInputStream().bufferedReader(StandardCharsets.UTF_8)
            val requestLine = reader.readLine().orEmpty()
            while (reader.readLine()?.isNotEmpty() == true) Unit
            val path = requestLine.split(' ').getOrNull(1).orEmpty()
            val body = when {
                path.startsWith("/config.json") -> """{"sites":[{"key":"local-js","name":"本地 TVBox JS","type":3,"api":"/drpy2.min.js","ext":"/site.js"}]}"""
                path.startsWith("/side-effect.js") -> "globalThis.__sideEffectsReady = true;"
                path.startsWith("/site.js") -> SITE_SCRIPT
                path.startsWith("/search?") -> """{"list":[{"id":"spider-man","title":"蜘蛛侠：JS 本地验收","img":"https://img.fixture.test/poster.jpg"}]}"""
                path.startsWith("/detail?") -> """{"list":[{"vod_id":"spider-man","vod_name":"蜘蛛侠：JS 本地验收","vod_play_from":"本地线路","vod_play_url":"正片${'$'}https://media.fixture.test/movie.m3u8"}]}"""
                else -> "{}"
            }
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            val output = client.getOutputStream()
            output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
            output.write(bytes)
            output.flush()
        }

        override fun close() {
            running.set(false)
            socket.close()
            worker.join(1_000)
        }

        private companion object {
            val SITE_SCRIPT = """
                import "./side-effect.js";
                if (!globalThis.__sideEffectsReady) throw new Error('side-effect import was skipped');
                async function searchContent(keyword) {
                  return await request(HOST + '/search?wd=' + encodeURIComponent(keyword));
                }
                async function detailContent(ids) {
                  return await request(HOST + '/detail?id=' + encodeURIComponent(ids[0]));
                }
                var rule = {
                  title: 'fixture',
                  host: '',
                  searchUrl: '/search?wd=**',
                  detailUrl: '/detail?id=fyid',
                  搜索: 'js: var data = JSON.parse(request(input)); setResult(data.list);',
                  二级: 'js: VOD = JSON.parse(request(input)).list[0];',
                  lazy: ''
                };
            """.trimIndent()
        }
    }
}
