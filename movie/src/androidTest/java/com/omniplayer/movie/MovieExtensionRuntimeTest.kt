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
import org.json.JSONArray
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class MovieExtensionRuntimeTest {
    @Test fun javascriptRulesRunInsideMovieFeature() {
        val arguments = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        val keyword = arguments.getString("movieSearchQuery").orEmpty()
        val expectedTitle = arguments.getString("movieSearchExpectedTitle").orEmpty()
        assertTrue("The test script must supply a search keyword and expected result title", keyword.isNotBlank() && expectedTitle.isNotBlank())
        FixtureServer(expectedTitle).use { server ->
            val source = MovieSource("fixture", "本地脚本", server.configUrl)
            val providers = MovieCatalog.providers(source)
            assertEquals(1, providers.size)
            assertEquals(3, providers.single().type)

            val result = MovieCatalog.fetch(source, keyword).single()
            assertEquals(expectedTitle, result.title)

            val detail = MovieCatalog.details(result)
            val media = MovieCatalog.resolveEpisode(detail, "local", "opaque-provider-id")
            assertEquals("https://media.fixture.test/resolved.m3u8", media.url)
            assertEquals("https://fixture.test/", media.headers["Referer"])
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
            val keyword = androidx.test.platform.app.InstrumentationRegistry.getArguments()
                .getString("movieSearchQuery").orEmpty()
            assertTrue("The test script must supply a search keyword", keyword.isNotBlank())
            val error = runCatching {
                MovieCatalog.fetch(MovieSource("broken-fixture", "本地配置", configUrl), keyword)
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

    private class FixtureServer(private val expectedTitle: String) : AutoCloseable {
        private val socket = ServerSocket(0)
        private val running = AtomicBoolean(true)
        val configUrl = "http://127.0.0.1:${socket.localPort}/config.json"
        private val worker = Thread(::serve, "movie-extension-fixture").apply { isDaemon = true; start() }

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
                path.startsWith("/search?") -> JSONObject().put("list", JSONArray().put(
                    JSONObject().put("id", "configured-result").put("title", expectedTitle).put("img", "https://img.fixture.test/poster.jpg")
                )).toString()
                path.startsWith("/detail?") -> JSONObject().put("list", JSONArray().put(
                    JSONObject().put("vod_id", "configured-result").put("vod_name", expectedTitle)
                        .put("vod_play_from", "本地线路").put("vod_play_url", "正片${'$'}https://media.fixture.test/movie.m3u8")
                )).toString()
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
                async function playerContent(flag, id, flags) {
                  return JSON.stringify({url: 'https://media.fixture.test/resolved.m3u8', header: {Referer: 'https://fixture.test/'}});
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
