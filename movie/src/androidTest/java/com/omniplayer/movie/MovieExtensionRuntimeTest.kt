package com.omniplayer.movie

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.movie.MovieCatalog
import com.omniplayer.movie.MovieApiProvider
import com.omniplayer.movie.MovieSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.Socket
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.io.ByteArrayOutputStream
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import org.json.JSONArray
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class MovieExtensionRuntimeTest {
    @Test fun retriesTransientCorruptJavaExtensionDownload() {
        val socket = ServerSocket(0)
        val requests = AtomicInteger()
        val validJar = ByteArrayOutputStream().also { bytes ->
            JarOutputStream(bytes).use { jar ->
                jar.putNextEntry(JarEntry("fixture/Marker.class"))
                jar.write(byteArrayOf(0))
                jar.closeEntry()
            }
        }.toByteArray()
        val server = Thread {
            runCatching {
                repeat(2) { attempt ->
                    socket.accept().use { client ->
                        val reader = client.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        reader.readLine()
                        while (reader.readLine()?.isNotEmpty() == true) Unit
                        val body = if (attempt == 0) byteArrayOf(0x50, 0x4B, 0x03, 0x04) else validJar
                        client.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/java-archive\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                            write(body)
                            flush()
                        }
                        requests.incrementAndGet()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val provider = MovieApiProvider(
                key = "transient-spider",
                name = "Transient spider",
                api = "csp_MissingAfterRetry",
                configUrl = "http://127.0.0.1:${socket.localPort}/config.json",
                type = 3,
                javaExtensionJar = "http://127.0.0.1:${socket.localPort}/spider.jar"
            )
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val error = runCatching { MovieCatalog.searchProvider(provider, "query", context) }.exceptionOrNull()
            val messages = generateSequence(error) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
            assertTrue("Second valid artifact must reach class loading: $messages", messages.contains("ClassNotFoundException"))
            assertEquals("A failed transfer must retry once", 2, requests.get())
        } finally {
            socket.close()
            server.join(1_000)
        }
    }

    @Test fun javaExtensionHttpUsesFeatureConnectionAndDeclaredCharset() {
        val socket = ServerSocket(0)
        val responseText = "频道搜索结果"
        val responseBody = responseText.toByteArray(Charset.forName("GBK"))
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = Thread {
            runCatching {
                repeat(3) {
                    socket.accept().use { client ->
                        val reader = client.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        val requestHeaders = mutableListOf(reader.readLine().orEmpty())
                        while (true) {
                            val header = reader.readLine().orEmpty()
                            if (header.isEmpty()) break
                            requestHeaders += header
                        }
                        requests += requestHeaders.joinToString("\n")
                        client.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=GBK\r\nContent-Length: ${responseBody.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                            write(responseBody)
                            flush()
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val originalSelector = ProxySelector.getDefault()
        try {
            ProxySelector.setDefault(object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> = listOf(
                    Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1))
                )
                override fun connectFailed(uri: URI, address: java.net.SocketAddress, error: java.io.IOException) = Unit
            })
            val address = "http://127.0.0.1:${socket.localPort}/search"
            val plainResponse = com.github.catvod.net.Net().get(address)
            val cookies = object : com.github.catvod.net.Net.Cookies {
                override fun getCookie(url: String) = "fixture=1"
                override fun setCookie(url: String, cookie: String) = true
            }
            val cookieNet = com.github.catvod.net.Net(cookies).apply { setBaseUrl(address) }
            val cookieResponse = cookieNet.get(address)
            val relativeResponse = cookieNet.get("/search")
            assertEquals("Loopback requests must bypass the global proxy and respect declared charset", responseText, plainResponse)
            assertEquals("Cookie-backed Net calls must work without explicit request headers", responseText, cookieResponse)
            assertEquals("TVBox Net must resolve absolute-path API requests against the configured source host", responseText, relativeResponse)
            assertTrue(requests[1].contains("Cookie: fixture=1", ignoreCase = true))
            assertTrue(requests[2].startsWith("GET /search "))
            assertTrue(requests[2].contains("Cookie: fixture=1", ignoreCase = true))
        } finally {
            ProxySelector.setDefault(originalSelector)
            socket.close()
            server.join(1_000)
        }
    }

    @Test fun rejectsImagePayloadAsJavaExtensionArchive() {
        val socket = ServerSocket(0)
        val body = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val server = Thread {
            runCatching {
                repeat(2) {
                    socket.accept().use { client ->
                        val reader = client.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        val requestLine = reader.readLine()
                        while (reader.readLine()?.isNotEmpty() == true) Unit
                        android.util.Log.i("MovieRuntimeFixture", "Serving image fixture for $requestLine")
                        client.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                            write(body)
                            flush()
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val provider = MovieApiProvider(
                key = "image-spider",
                name = "Image spider",
                api = "csp_Missing",
                configUrl = "http://127.0.0.1:${socket.localPort}/config.json",
                type = 3,
                javaExtensionJar = "http://127.0.0.1:${socket.localPort}/spider.jar"
            )
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val error = runCatching { MovieCatalog.searchProvider(provider, "query", context) }.exceptionOrNull()
            val messages = generateSequence(error) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
            assertTrue("A non-JAR response must be diagnosed before class loading: $messages", messages.contains("not a valid JAR archive"))
            val retryError = runCatching { MovieCatalog.searchProvider(provider, "query", context) }.exceptionOrNull()
            val retryMessages = generateSequence(retryError) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
            assertTrue("The invalid artifact must be briefly cached instead of downloaded for each provider: $retryMessages", retryMessages.contains("retry is deferred"))
        } finally {
            socket.close()
            server.join(1_000)
        }
    }

    @Test fun legacyJavaSpiderRuntimeAliasesArePresent() {
        assertEquals("Legacy Java spiders link Init.d as an integer", 0, com.github.catvod.spider.Init.d)
        assertFalse("Legacy host compatibility flag must default to false", com.github.catvod.spider.Init.f)
        assertFalse("Legacy host compatibility flag must default to false", com.github.catvod.spider.Init.i)
        assertFalse("Movie playback must not expose a host TVBox WebView", com.github.catvod.spider.Init.canOpenWebView())
        assertFalse("OmniPlayer has no TVBox cloud-drive proxy to initialize", com.github.catvod.spider.Init.initAliProxy(""))
        assertFalse("OmniPlayer has no TVBox Sing-Box proxy to initialize", com.github.catvod.spider.Init.initSingBox("", "", ""))
        assertFalse("OmniPlayer has no TVBox Telegram search proxy", com.github.catvod.spider.Init.initTGSearch(""))
        assertFalse("OmniPlayer has no TVBox WGCF proxy", com.github.catvod.spider.Init.initWgcf("", "", ""))
    }

    @Test fun javascriptRulesRunInsideMovieFeature() {
        val arguments = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        val keyword = arguments.getString("movieSearchQuery").orEmpty()
        val expectedTitle = arguments.getString("movieSearchExpectedTitle").orEmpty()
        assumeTrue("Provide movieSearchQuery and movieSearchExpectedTitle to run external script fixture", keyword.isNotBlank() && expectedTitle.isNotBlank())
        FixtureServer(expectedTitle).use { server ->
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val source = MovieSource("fixture", "本地脚本", server.configUrl)
            val providers = MovieCatalog.providers(source)
            assertEquals(1, providers.size)
            assertEquals(3, providers.single().type)
            assertTrue("TVBox boolean searchable=true must keep its provider in searches", providers.single().searchable)

            val result = runCatching {
                MovieCatalog.searchProvider(providers.single(), keyword, context).single()
            }.getOrElse { throw AssertionError("TVBox JS fixture failed: ${it.stackTraceToString()}", it) }
            assertEquals(expectedTitle, result.title)

            val detail = MovieCatalog.details(result, context)
            val media = MovieCatalog.resolveEpisode(detail, "local", "opaque-provider-id", context)
            assertEquals("https://media.fixture.test/resolved.m3u8", media.url)
            assertEquals("https://fixture.test/", media.headers["Referer"])
            assertEquals("正片", MovieCatalog.episodes(detail).single().second.substringBefore('|'))
            assertEquals("https://media.fixture.test/movie.m3u8", MovieCatalog.episodes(detail).single().second.substringAfter('|'))
        }
    }

    @Test fun drpyInitializationLoadsExtensionIntoItsModuleScope() {
        DrpyFixtureServer().use { server ->
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val source = MovieSource("drpy-fixture", "Drpy fixture", server.configUrl)
            val provider = MovieCatalog.providers(source).single()
            val result = MovieCatalog.searchProvider(provider, "query", context).single()
            assertEquals("Drpy query", result.title)
        }
    }

    @Test fun htmlSourceResponseIsRejectedInsteadOfMasqueradingAsCms() {
        val serverSocket = ServerSocket(0)
        val configUrl = "http://127.0.0.1:${serverSocket.localPort}/tv"
        val server = Thread {
            val client = runCatching { serverSocket.accept() }.getOrNull() ?: return@Thread
            client.use { connection ->
                val reader = connection.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                reader.readLine()
                while (reader.readLine()?.isNotEmpty() == true) Unit
                val body = "<html>Unavailable source</html>".toByteArray(StandardCharsets.UTF_8)
                connection.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                    write(body)
                    flush()
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val error = runCatching { MovieCatalog.providers(MovieSource("html-source", "HTML source", configUrl)) }.exceptionOrNull()
            assertNotNull("An HTML page must not be accepted as a CMS API", error)
            assertTrue("Unsupported source payload must be classified: ${error?.javaClass?.name}: ${error?.message}", error is UnsupportedMovieSourceException)
            assertTrue(error!!.message.orEmpty(), error.message.orEmpty().contains("\u63a5\u53e3\u6e90\u672a\u8fd4\u56de\u6709\u6548"))
        } finally {
            serverSocket.close()
            server.join(1_000)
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
                        """{"sites":[{"key":"broken","name":"broken","type":1,"api":"/broken.php"},{"key":"empty","name":"empty","type":1,"api":"/empty.php"}]}"""
                    } else "{}"
                    val isBrokenProvider = path.startsWith("/broken.php")
                    val status = when {
                        isConfig -> "200 OK"
                        isBrokenProvider -> "503 Service Unavailable"
                        else -> "200 OK"
                    }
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
            assumeTrue("Provide movieSearchQuery to run provider diagnosis fixture", keyword.isNotBlank())
            val error = runCatching {
                MovieCatalog.fetch(MovieSource("broken-fixture", "本地配置", configUrl), keyword)
            }.exceptionOrNull()
            assertNotNull("The failing provider must return an error", error)
            val message = error!!.message.orEmpty()
            assertTrue(message, message.contains("\u672a\u641c\u7d22\u5230\u7ed3\u679c"))
            assertTrue(message, message.contains("\u90e8\u5206\u63a5\u53e3\u8bf7\u6c42\u5931\u8d25"))
            assertTrue(message, message.contains("broken"))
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
            android.util.Log.i("MovieRuntimeFixture", "Serving source fixture for $requestLine")
            val path = requestLine.split(' ').getOrNull(1).orEmpty()
            val body = when {
                path.startsWith("/config.json") -> """{"sites":[{"key":"local-js","name":"本地 TVBox JS","type":3,"api":"/drpy2.min.js","ext":"/site.js","searchable":true}]}"""
                path.startsWith("/side-effect.js") -> "globalThis.__sideEffectsReady = true;"
                path.startsWith("/defaults.js") -> "export default{marker:'default-export-ok'};"
                path.startsWith("/compact.js") -> "function buildRows(keyword) { return JSON.stringify({list:[{id:'configured-result',title:keyword}]}); };export{buildRows};"
                path.startsWith("/common.js") -> "export function buildRows(keyword) { return JSON.stringify({list:[{id:'configured-result',title:keyword}]}); }"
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
                // Imports can follow provider header comments.
                var moduleBootstrap = 1; (function(){ globalThis.__moduleBootstrap = moduleBootstrap; })();
                import "./side-effect.js"; import assets from '\x61ssets:\x2f\x2fjs\x2flib\x2fcheerio.min.js'; import '\x61ssets:\x2f\x2fjs\x2flib\x2fcrypto-js.js'; import defaults from "./defaults.js";
                import { buildRows as compiledRows } from "./compact.js";
                import {
                  buildRows as createRows
                } from "./common.js";
                import{buildRows as compactRows}from"./common.js";
                if (!globalThis.__sideEffectsReady) throw new Error('side-effect import was skipped');
                  if (typeof assets.load !== 'function') throw new Error('TVBox Cheerio asset import was not resolved');
                  if (typeof CryptoJS === 'undefined' || typeof CryptoJS.SHA256 !== 'function') throw new Error('TVBox CryptoJS asset import was not resolved');
                if (defaults.marker !== 'default-export-ok') throw new Error('compact default export was not loaded');
                if (JSON.parse(compiledRows('compact')).list[0].title !== 'compact') throw new Error('minified module export was not loaded');
                async function searchContent(keyword) {
                  if (typeof createRows !== 'function') throw new Error('named import was not bound');
                  if (compactRows !== createRows) throw new Error('compact import syntax was not bound');
                  if (pg !== 1 || MY_PAGE !== 1) throw new Error('TVBox search page globals were not initialized');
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

    private class DrpyFixtureServer : AutoCloseable {
        private val socket = ServerSocket(0)
        private val running = AtomicBoolean(true)
        val configUrl = "http://127.0.0.1:${socket.localPort}/config.json"
        private val worker = Thread(::serve, "movie-drpy-fixture").apply { isDaemon = true; start() }

        private fun serve() {
            while (running.get()) {
                val client = runCatching { socket.accept() }.getOrNull() ?: return
                client.use { connection ->
                    val reader = connection.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                    val request = reader.readLine().orEmpty()
                    while (reader.readLine()?.isNotEmpty() == true) Unit
                    val path = request.split(' ').getOrNull(1).orEmpty()
                    val body = when {
                        path.startsWith("/config.json") ->
                            """{"sites":[{"key":"drpy","name":"Drpy fixture","type":3,"api":"/drpy.min.js","ext":"/drpy.json"}]}"""
                        path.startsWith("/drpy.json") -> """{"prefix":"Drpy"}"""
                        path.startsWith("/drpy.min.js") -> """
                            var rule = {};
                            function init(ext) { rule = JSON.parse(__tvRequest(ext, '{}')); }
                            function search(keyword) { return JSON.stringify({list:[{id:'item',title:rule.prefix+' '+keyword}]}); }
                            function home() { return JSON.stringify({list:[]}); }
                            function DRPY() { return {init:init,search:search,home:home}; }
                            export default {init:init,search:search,home:home,DRPY:DRPY};
                        """.trimIndent()
                        else -> "{}"
                    }
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    connection.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            }
        }

        override fun close() {
            running.set(false)
            socket.close()
            worker.join(1_000)
        }
    }
}
