package com.omniplayer.movie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class MovieCatalogTest {
    @Test fun movieHttpConnectionNormalizesInternationalizedDomainNames() {
        assertEquals(
            "http://www.xn--sss604efuw.net/tv?q=%E4%BD%A0",
            MovieHttpConnection.normalizeAddress("http://www.\u996d\u592a\u786c.net/tv?q=%E4%BD%A0")
        )
        assertEquals(
            "https://api.example.test/search?q=movie",
            MovieHttpConnection.normalizeAddress("https://api.example.test/search?q=movie")
        )
    }

    @Test fun explicitProviderErrorPayloadDoesNotLookLikeAnEmptySearch() {
        val provider = MovieApiProvider("gone", "Gone provider", "https://source.example/api", "config", 1)
        val error = runCatching {
            MovieCatalog.parseRows("""{"error":"API endpoint does not exist"}""", provider)
        }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("API endpoint does not exist"))
    }

    @Test fun sourceDiscoveryRetriesOneTransientServerFailure() {
        val server = ServerSocket(0)
        val attempts = AtomicInteger()
        val validConfig = """{"sites":[{"key":"retry","name":"Retry","api":"https://retry.example/api","type":1}]}"""
        val worker = Thread {
            runCatching {
                repeat(2) { attempt ->
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        reader.readLine()
                        while (reader.readLine()?.isNotEmpty() == true) Unit
                        val body = if (attempt == 0) "temporary" else validConfig
                        val status = if (attempt == 0) "503 Service Unavailable" else "200 OK"
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 $status\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                            write(bytes)
                            flush()
                        }
                        attempts.incrementAndGet()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val providers = MovieCatalog.providers(
                MovieSource("retry-${server.localPort}", "Retry", "http://127.0.0.1:${server.localPort}/config")
            )
            assertEquals("Retry", providers.single().name)
            assertEquals("The source request should retry a transient 503 exactly once", 2, attempts.get())
        } finally {
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun partialProviderDiscoveryIsReusedBrieflyButRefreshedSoonerThanCompleteCatalogs() {
        assertTrue(MovieCatalog.isProviderCacheFresh(1_000L, discoveryComplete = false, nowMs = 29_000L))
        assertFalse(MovieCatalog.isProviderCacheFresh(1_000L, discoveryComplete = false, nowMs = 31_000L))
        assertTrue(MovieCatalog.isProviderCacheFresh(1_000L, discoveryComplete = true, nowMs = 14 * 60 * 1_000L))
        assertFalse(MovieCatalog.isProviderCacheFresh(1_000L, discoveryComplete = true, nowMs = 16 * 60 * 1_000L))
    }

    @Test fun sourceRefreshEnablesVerifiedSourcesAndDisablesUnavailableOnes() {
        assertEquals(true, MovieSourceRefreshPolicy.enabledAfterCheck(false, true))
        assertEquals(false, MovieSourceRefreshPolicy.enabledAfterCheck(true, false))
        assertEquals(false, MovieSourceRefreshPolicy.enabledAfterCheck(false, null))
        assertEquals(true, MovieSourceRefreshPolicy.enabledAfterCheck(true, null))
    }

    @Test fun temporarySourceDiscoveryFailureDoesNotDisablePreviouslyEnabledSource() {
        val server = ServerSocket(0)
        val requests = AtomicInteger()
        val worker = Thread {
            repeat(3) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        val request = reader.readLine().orEmpty()
                        while (reader.readLine()?.isNotEmpty() == true) Unit
                        val configRequest = request.contains("/config")
                        val body = if (configRequest) {
                            """{"urls":["http://127.0.0.1:${server.localPort}/child"]}""".toByteArray(StandardCharsets.UTF_8)
                        } else {
                            "temporarily unavailable".toByteArray(StandardCharsets.UTF_8)
                        }
                        val status = if (configRequest) "200 OK" else "503 Service Unavailable"
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 $status\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                            write(body)
                            flush()
                        }
                        requests.incrementAndGet()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val result = MovieCatalog.checkSource(
                MovieSource("temporary-${server.localPort}", "Temporary", "http://127.0.0.1:${server.localPort}/config"),
                null,
                emptyList()
            )

            assertEquals(null, result.available)
            assertEquals(true, MovieSourceRefreshPolicy.enabledAfterCheck(true, result.available))
            assertEquals(3, requests.get())
        } finally {
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun playbackProbeCandidatesRotateAcrossProvidersBeforeCheckingNextResult() {
        fun item(providerKey: String, id: String): MovieItem {
            val provider = MovieApiProvider(providerKey, providerKey, "https://$providerKey.test/vod", "config", 1)
            return MovieItem(id, id, "", provider.name, provider.api, provider = provider)
        }

        val candidates = MovieCatalog.playbackProbeCandidates(
            listOf(item("first", "a1"), item("first", "a2"), item("second", "b1"), item("second", "b2"))
        )

        assertEquals(listOf("a1", "b1", "a2", "b2"), candidates.map { it.id })
    }

    @Test fun javascriptProvidersNeverTreatSharedScriptRuntimesAsJavaJars() {
        val site = JSONObject()
            .put("key", "drpy")
            .put("name", "JavaScript source")
            .put("type", 3)
            .put("api", "./rules/catalog.js")
            .put("ext", "./rules/catalog.json")
        val provider = MovieCatalog.parseConfiguredProvider(
            site,
            "https://source.example/config.json",
            "Source",
            "./js/drpy2.min.js"
        )!!

        assertEquals("https://source.example/rules/catalog.js", provider.api)
        assertEquals("https://source.example/rules/catalog.json", provider.extension)
        assertEquals("", provider.javaExtensionJar)
    }

    @Test fun sourceDiscoveryKeepsEveryProviderInLargeSourceConfigurations() {
        val server = ServerSocket(0)
        val port = server.localPort
        val sites = JSONArray().apply {
            repeat(320) { index ->
                put(
                    JSONObject()
                        .put("key", "provider-$index")
                        .put("name", "Provider $index")
                        .put("api", "https://provider-$index.example/api")
                        .put("type", 1)
                )
            }
        }
        val body = JSONObject().put("sites", sites).toString().toByteArray(StandardCharsets.UTF_8)
        val worker = Thread {
            runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                    while (reader.readLine().orEmpty().isNotEmpty()) Unit
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                        write(body)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val discovered = MovieCatalog.providers(MovieSource("provider-limit-$port", "Provider fixture", "http://127.0.0.1:$port/config"))
            assertEquals(320, discovered.size)
            assertEquals("provider-319", discovered.last().key)
        } finally {
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun sourceDiscoveryKeepsChildConfigsBeyondTheOldSixteenEntryLimit() {
        val server = ServerSocket(0)
        val running = AtomicBoolean(true)
        val port = server.localPort
        val childCount = 20
        val root = JSONObject().put("urls", JSONArray().apply {
            repeat(childCount) { index -> put("http://127.0.0.1:$port/child-$index") }
        }).toString()
        val worker = Thread {
            while (running.get()) runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                    val path = reader.readLine().orEmpty().substringAfter(' ').substringBefore(' ')
                    while (reader.readLine().orEmpty().isNotEmpty()) Unit
                    val index = path.substringAfterLast('-').toIntOrNull()
                    val body = if (path == "/config") root else {
                        JSONObject().put("sites", JSONArray().put(
                            JSONObject().put("key", "child-$index").put("name", "Child $index")
                                .put("api", "https://child-$index.example/api").put("type", 1)
                        )).toString()
                    }
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val discovered = MovieCatalog.providers(MovieSource("child-limit-$port", "Child fixture", "http://127.0.0.1:$port/config"))
            assertEquals(childCount, discovered.size)
            assertTrue(discovered.any { it.key == "child-19" })
        } finally {
            running.set(false)
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun multiSourceDiscoveryDoesNotDropProvidersAfterTheFirstEightPerChild() {
        val server = ServerSocket(0)
        val port = server.localPort
        val root = JSONObject().put("urls", JSONArray().put("http://127.0.0.1:$port/many").put("http://127.0.0.1:$port/small"))
            .toString()
        val worker = Thread {
            runCatching {
                repeat(3) {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        val path = reader.readLine().orEmpty().substringAfter(' ').substringBefore(' ')
                        while (reader.readLine().orEmpty().isNotEmpty()) Unit
                        val body = if (path == "/config") root else {
                            val prefix = path.removePrefix("/")
                            val count = if (prefix == "many") 12 else 2
                            JSONObject().put("sites", JSONArray().apply {
                                repeat(count) { index ->
                                    put(
                                        JSONObject().put("key", "$prefix-$index").put("name", "$prefix $index")
                                            .put("api", "https://$prefix-$index.example/api").put("type", 1)
                                    )
                                }
                            }).toString()
                        }
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                            write(bytes)
                            flush()
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val result = MovieCatalog.discoverProviders("http://127.0.0.1:$port/config", "Multi child fixture", 5_000L)
            val discovered = result.providers
            assertEquals(14, discovered.size)
            assertTrue("Later providers remain searchable in a child catalog", discovered.any { it.key == "many-11" })
            assertTrue("Every configured child responded", result.complete)
        } finally {
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun parallelDiscoveryFetchesDuplicateChildConfigOnlyOnce() {
        val server = ServerSocket(0)
        val port = server.localPort
        val childRequests = AtomicInteger()
        val root = JSONObject().put("urls", JSONArray()
            .put("http://127.0.0.1:$port/child")
            .put("http://127.0.0.1:$port/child")
        ).toString()
        val worker = Thread {
            runCatching {
                repeat(3) {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        val path = reader.readLine().orEmpty().substringAfter(' ').substringBefore(' ')
                        while (reader.readLine().orEmpty().isNotEmpty()) Unit
                        val body = if (path == "/config") root else {
                            childRequests.incrementAndGet()
                            JSONObject().put("sites", JSONArray().put(
                                JSONObject().put("key", "duplicate-child").put("name", "Duplicate child")
                                    .put("api", "https://duplicate.example/api").put("type", 1)
                            )).toString()
                        }
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                            write(bytes)
                            flush()
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val result = MovieCatalog.discoverProviders("http://127.0.0.1:$port/config", "Duplicate fixture", 5_000L)
            assertEquals(listOf("duplicate-child"), result.providers.map { it.key })
            assertEquals(1, childRequests.get())
            assertTrue(result.complete)
        } finally {
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun failedChildConfigMarksOtherwiseUsableDiscoveryAsPartial() {
        val server = ServerSocket(0)
        val port = server.localPort
        val root = JSONObject().put("urls", JSONArray()
            .put("http://127.0.0.1:$port/many")
            .put("http://127.0.0.1:$port/broken")
        ).toString()
        val worker = Thread {
            runCatching {
                repeat(4) {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        val path = reader.readLine().orEmpty().substringAfter(' ').substringBefore(' ')
                        while (reader.readLine().orEmpty().isNotEmpty()) Unit
                        val status: String
                        val body: String
                        if (path == "/config") {
                            status = "200 OK"
                            body = root
                        } else if (path == "/broken") {
                            status = "503 Service Unavailable"
                            body = "temporarily unavailable"
                        } else {
                            status = "200 OK"
                            body = JSONObject().put("sites", JSONArray().put(
                                JSONObject().put("key", "available-child").put("name", "Available child")
                                    .put("api", "https://available.example/api").put("type", 1)
                            )).toString()
                        }
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                            write(bytes)
                            flush()
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val result = MovieCatalog.discoverProviders("http://127.0.0.1:$port/config", "Partial fixture", 5_000L)
            assertEquals(listOf("available-child"), result.providers.map { it.key })
            assertFalse("A failed child must not be cached as a complete directory", result.complete)
        } finally {
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun incompleteRefreshKeepsPreviouslyWorkingProvidersAndUsesShortCache() {
        val server = ServerSocket(0)
        val port = server.localPort
        val running = AtomicBoolean(true)
        val failSecondChild = AtomicBoolean(false)
        val root = JSONObject().put("urls", JSONArray()
            .put("http://127.0.0.1:$port/first")
            .put("http://127.0.0.1:$port/second")
        ).toString()
        val worker = Thread {
            while (running.get()) runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                    val path = reader.readLine().orEmpty().substringAfter(' ').substringBefore(' ')
                    while (reader.readLine().orEmpty().isNotEmpty()) Unit
                    val broken = path == "/second" && failSecondChild.get()
                    val status = if (broken) "503 Service Unavailable" else "200 OK"
                    val body = if (path == "/config") root else {
                        val key = path.removePrefix("/")
                        JSONObject().put("sites", JSONArray().put(
                            JSONObject().put("key", key).put("name", key)
                                .put("api", "https://$key.example/api").put("type", 1)
                        )).toString()
                    }
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val source = MovieSource("partial-cache-$port", "Partial cache fixture", "http://127.0.0.1:$port/config")

        try {
            assertEquals(setOf("first", "second"), MovieCatalog.providers(source, forceRefresh = true).map { it.key }.toSet())
            assertEquals(true, MovieCatalog.cachedProviderDirectoryIsComplete(source))

            failSecondChild.set(true)
            val afterTransientFailure = MovieCatalog.providers(source, forceRefresh = true)
            assertEquals(setOf("first", "second"), afterTransientFailure.map { it.key }.toSet())
            assertEquals(false, MovieCatalog.cachedProviderDirectoryIsComplete(source))
            assertEquals(setOf("first", "second"), MovieCatalog.providers(source).map { it.key }.toSet())
        } finally {
            running.set(false)
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun javaProvidersKeepJarAndMd5ForTheCompatibilityLoader() {
        val provider = MovieCatalog.parseConfiguredProvider(
            JSONObject().put("key", "java").put("name", "Java source").put("type", 3).put("api", "csp_Demo"),
            "https://source.example/config.json",
            "Source",
            "./extensions/provider.jar;md5=abc123"
        )!!

        assertEquals("https://source.example/extensions/provider.jar;md5=abc123", provider.javaExtensionJar)
    }

    @Test fun javascriptProviderSearchableFlagAcceptsTvBoxBooleansAndNumbers() {
        fun searchable(value: Any?): Boolean = MovieCatalog.parseConfiguredProvider(
            JSONObject().put("key", "searchable-test").put("name", "TVBox JS")
                .put("type", 3).put("api", "./rules/catalog.js").put("searchable", value),
            "https://source.example/config.json",
            "Source",
            ""
        )!!.searchable

        assertTrue(searchable(true))
        assertTrue(searchable("true"))
        assertTrue(searchable(1))
        assertTrue(searchable("1"))
        assertEquals(false, searchable(false))
        assertEquals(false, searchable("false"))
        assertEquals(false, searchable(0))
        assertEquals(false, searchable("0"))
        assertTrue(searchable(null))
    }

    @Test fun javaProvidersAcceptExtensionArtifactsWithNonJarFileNames() {
        val provider = MovieCatalog.parseConfiguredProvider(
            JSONObject().put("key", "java-disguised").put("name", "Java source")
                .put("type", 3).put("api", "csp_Demo"),
            "https://source.example/config.json",
            "Source",
            "https://cdn.example/download/provider.png;md5;0123456789abcdef0123456789abcdef"
        )!!

        assertEquals(
            "https://cdn.example/download/provider.png;md5;0123456789abcdef0123456789abcdef",
            provider.javaExtensionJar
        )
    }

    @Test fun libraryIdentityIncludesProviderWhenDifferentSourcesReuseAnId() {
        val first = MovieItem("42", "Example Movie", "", "源一", "api-one", provider = MovieApiProvider("one", "源一", "api-one", "config", 1))
        val second = MovieItem("42", "Example Movie", "", "源二", "api-two", provider = MovieApiProvider("two", "源二", "api-two", "config", 1))
        assertNotEquals(first.recordKey, second.recordKey)
    }

    @Test fun parsesStandardCmsRowsAndVodPlayLines() {
        val items = MovieCatalog.parseRows(
            """{"code":1,"list":[{"vod_id":"42","vod_name":"蜘蛛侠","vod_pic":"https://img.test/poster.jpg","vod_play_from":"线路一\u0024\u0024\u0024线路二","vod_play_url":"正片\u0024https://media.test/a.m3u8#第2集\u0024https://media.test/b.m3u8\u0024\u0024\u0024备用\u0024https://media.test/c.mp4"}]}""",
            "测试源", "https://api.test/provide/vod/"
        )
        assertEquals(1, items.size)
        assertEquals("蜘蛛侠", items.single().title)
        assertEquals(3, MovieCatalog.episodes(items.single()).size)
        assertEquals("https://media.test/a.m3u8", MovieCatalog.episodes(items.single()).first().second.substringAfter('|'))
    }

    @Test fun parsesNestedGenericRowsAndArrayBasedPlaybackEntries() {
        val body = """{"payload":{"groups":{"records":[{"video":{"mediaId":27,"mediaName":"Generic title"},"streams":[{"name":"Episode 4","url":"https://media.test/opaque"}]}]}}}"""
        val item = MovieCatalog.parseRows(body, "Generic", "https://api.test/catalog").single()

        assertEquals("27", item.id)
        assertEquals("Generic title", item.title)
        assertEquals("Episode 4|https://media.test/opaque", MovieCatalog.episodes(item).single().second)
    }

    @Test fun validatesReturnedMediaInsteadOfAcceptingAnyHttpAddress() {
        val playlist = "#EXTM3U\n#EXTINF:6,Episode\nsegment.ts\n#EXT-X-ENDLIST".toByteArray(StandardCharsets.UTF_8)
        val html = "<html><body>Continue verification</body></html>".toByteArray(StandardCharsets.UTF_8)

        assertTrue(MovieCatalog.isPlayableMediaResponse(200, "application/vnd.apple.mpegurl", "https://media.test/video.m3u8", playlist))
        assertEquals(false, MovieCatalog.isPlayableMediaResponse(200, "text/html", "https://media.test/watch", html))
        assertEquals(false, MovieCatalog.isPlayableMediaResponse(404, "video/mp4", "https://media.test/missing.mp4", byteArrayOf(1, 2, 3)))
    }

    @Test fun sourceRefreshFindsPlayableRouteAfterFirstThreeDeadEpisodes() {
        val server = ServerSocket(0)
        val running = AtomicBoolean(true)
        val port = server.localPort
        val worker = Thread {
            while (running.get()) runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                    val request = reader.readLine().orEmpty()
                    while (reader.readLine().orEmpty().isNotEmpty()) Unit
                    val status: String
                    val type: String
                    val body: ByteArray
                    if (request.contains("/config")) {
                        status = "200 OK"
                        type = "application/json; charset=utf-8"
                        body = """{"sites":[{"name":"Fixture","api":"http://127.0.0.1:$port/vod","type":1}]}""".toByteArray(StandardCharsets.UTF_8)
                    } else if (request.contains("/vod")) {
                        status = "200 OK"
                        type = "application/json; charset=utf-8"
                        val routes = (1..3).joinToString("#") { "Dead $it\$http://127.0.0.1:$port/dead$it.mp4" } +
                            "#Fourth\$http://127.0.0.1:$port/good.m3u8"
                        body = """{"list":[{"vod_id":"1","vod_name":"Fixture video","vod_play_from":"Direct","vod_play_url":${org.json.JSONObject.quote(routes)}}]}""".toByteArray(StandardCharsets.UTF_8)
                    } else if (request.contains("/good.m3u8")) {
                        status = "200 OK"
                        type = "application/vnd.apple.mpegurl"
                        body = "#EXTM3U\n#EXTINF:5,\n/good/segment.ts\n#EXT-X-ENDLIST".toByteArray(StandardCharsets.UTF_8)
                    } else if (request.contains("/good/segment.ts")) {
                        status = "200 OK"
                        type = "video/mp2t"
                        body = ByteArray(376).apply { this[0] = 0x47; this[188] = 0x47 }
                    } else {
                        status = "404 Not Found"
                        type = "text/plain"
                        body = "missing".toByteArray(StandardCharsets.UTF_8)
                    }
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                        write(body)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val result = MovieCatalog.checkSource(MovieSource("fixture", "Fixture", "http://127.0.0.1:$port/config"), null, emptyList())
            assertEquals(true, result.available)
        } finally {
            running.set(false)
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun rejectsRowsWithoutStableIdOrTitle() {
        val items = MovieCatalog.parseRows(
            """{"list":[{"vod_id":"1","vod_name":"有效"},{"vod_id":"2"},{"vod_name":"无ID"}]}""",
            "源", "https://api.test/"
        )
        assertEquals(listOf("有效"), items.map { it.title })
    }

    @Test fun parsesNestedStringPayloadAndAlternateCmsFieldNames() {
        val body = """{"code":200,"data":"{\"results\":[{\"videoId\":\"42\",\"videoName\":\"Sample\",\"poster\":\"https://img.test/a.jpg\"}]}"}"""
        val items = MovieCatalog.parseRows(body, "Compatible", "https://api.test/vod")

        assertEquals(1, items.size)
        assertEquals("42", items.single().id)
        assertEquals("Sample", items.single().title)
        assertEquals("https://img.test/a.jpg", items.single().poster)
    }

    @Test fun parsesResultObjectWithAlternateListAndFieldNames() {
        val items = MovieCatalog.parseRows(
            """{"result":{"data":{"movie_list":[{"movie_id":"m7","movie_name":"Sample","cover_url":"https://img.test/m7.jpg","playFrom":"Main","playUrl":"Episode 1${'$'}https://media.test/m7.mp4"}]}}}""",
            "Compatible", "https://api.test/vod"
        )

        assertEquals(1, items.size)
        assertEquals("m7", items.single().id)
        assertEquals("Sample", items.single().title)
        assertEquals("https://img.test/m7.jpg", items.single().poster)
        assertEquals("https://media.test/m7.mp4", MovieCatalog.episodes(items.single()).single().second.substringAfter('|'))
    }

    @Test fun playerFavoritesRemainDirectlyPlayableAndSearchRecordsDoNotBecomeMedia() {
        val mediaUrl = "https://media.test/favorite.m3u8"
        val favorite = MovieRecord("favorite", "测试收藏", mediaUrl, "影视播放").toMovieItem()
        val search = MovieRecord("search:test", "关键词", "关键词", "影视播放", kind = MovieRecord.KIND_SEARCH).toMovieItem()

        assertEquals(mediaUrl, MovieCatalog.episodes(favorite).single().second.substringAfter('|'))
        assertTrue(MovieCatalog.episodes(search).isEmpty())
    }

    @Test fun replacesCmsListActionAndEncodesSearchTerm() {
        assertEquals(
            "https://api.test/vod?token=abc&ac=videolist&wd=%E8%9C%98%E8%9B%9B%E4%BE%A0",
            MovieCatalog.withQuery("https://api.test/vod?ac=list&token=abc", "videolist", mapOf("wd" to "蜘蛛侠"))
        )
    }

    @Test fun unverifiedHomeRowsDoNotBlockSearchablePlayableCmsSource() {
        val server = ServerSocket(0)
        val running = AtomicBoolean(true)
        val homeRowsAvailable = AtomicBoolean(true)
        val searchAttempts = AtomicInteger()
        val port = server.localPort
        val worker = Thread {
            while (running.get()) runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                    val request = reader.readLine().orEmpty()
                    while (reader.readLine().orEmpty().isNotEmpty()) Unit
                    val body = when {
                        request.contains("/config") -> """{"sites":[{"name":"Fixture","api":"http://127.0.0.1:$port/vod","type":1}]}"""
                        request.contains("/video.m3u8") -> "#EXTM3U\n#EXTINF:5,\nsegment.ts\n#EXT-X-ENDLIST"
                        request.contains("/segment.ts") -> "transport stream sample"
                        request.contains("wd=empty") -> """{"list":[]}"""
                        request.contains("wd=") && searchAttempts.incrementAndGet() == 1 -> """{"list":[{"vod_id":"loading","vod_name":"爬虫组件加载中，请稍候"}]}"""
                        request.contains("wd=") -> """{"list":[{"vod_id":"1","vod_name":"Search result","vod_play_from":"Direct","vod_play_url":"Episode${'$'}http://127.0.0.1:$port/video.m3u8"}]}"""
                        homeRowsAvailable.get() -> """{"list":[{"vod_id":"home","vod_name":"Home item"}]}"""
                        else -> """{"list":[]}"""
                    }
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    socket.getOutputStream().apply {
                        val type = when {
                            request.contains("/video.m3u8") -> "application/vnd.apple.mpegurl"
                            request.contains("/segment.ts") -> "video/mp2t"
                            else -> "application/json; charset=utf-8"
                        }
                        write("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val source = MovieSource("local-fixture", "Fixture", "http://127.0.0.1:$port/config")

        try {
            assertEquals(true, MovieCatalog.checkSource(source, null, emptyList()).available)
            assertEquals(true, MovieCatalog.checkSource(source, null, listOf("recent query")).available)
            homeRowsAvailable.set(false)
            val emptySearch = MovieCatalog.checkSource(source, null, listOf("empty"))
            assertEquals(null, emptySearch.available)
            assertEquals("首页和最近搜索词都没有返回影视数据；结果不足以判定接口失效，保留当前状态", emptySearch.message)
        } finally {
            running.set(false)
            server.close()
            worker.join(1_000)
        }
    }

    @Test fun stripsBomAndHashCommentLinesFromProviderConfig() {
        val json = MovieCatalog.normalizeConfig("\uFEFF{\n  \"sites\": [],\n  # provider comment\n  // legacy comment\n  \"lives\": []\n}")
        assertEquals("{\n  \"sites\": [],\n  \"lives\": []\n}", json)
    }

    @Test fun acceptsConfigPayloadsWrappedAsJsonStringsOrArrays() {
        val config = JSONObject().put("sites", JSONArray().put(JSONObject().put("name", "provider").put("api", "https://api.test/vod")))
        val objectRoot = MovieCatalog.parseConfigObject(JSONObject().put("data", config.toString()).toString())
        val arrayRoot = MovieCatalog.parseConfigObject(JSONArray().put("https://one.test/config.json").put("https://two.test/config.json").toString())

        assertEquals("provider", objectRoot?.getJSONArray("sites")?.getJSONObject(0)?.getString("name"))
        assertEquals(2, arrayRoot?.getJSONArray("urls")?.length())
    }

    @Test fun parsesCmsDataWrappedInAStringAndPlainTvBoxPlayerUrls() {
        val row = JSONObject().put("vod_id", "42").put("vod_name", "测试剧")
        val payload = JSONObject().put("data", JSONObject().put("list", JSONArray().put(row)).toString()).toString()
        val items = MovieCatalog.parseRows(payload, "测试源", "https://api.test/vod")
        val media = MovieCatalog.parseMediaResponse("https://media.test/video.m3u8", "https://page.test/episode")

        assertEquals(listOf("测试剧"), items.map { it.title })
        assertEquals("https://media.test/video.m3u8", media.url)
    }

    @Test fun extractsGenericMediaAddressFromAnEmbeddedHtmlPlayer() {
        val html = """
            <script>const vid = 'https://media.test/episode/index.m3u8';</script>
        """.trimIndent()

        assertEquals(
            "https://media.test/episode/index.m3u8",
            MovieCatalog.extractEmbeddedMediaAddress("https://page.test/watch/42", html)
        )
        assertEquals(
            "https://page.test/assets/trailer.mp4",
            MovieCatalog.extractEmbeddedMediaAddress("https://page.test/watch/42", "<video src='/assets/trailer.mp4'>")
        )
        assertEquals(
            "https://media.test/video.m3u8?token=a&quality=1",
            MovieCatalog.extractEmbeddedMediaAddress(
                "https://page.test/watch/42",
                "<script>const videoUrl = 'https://media.test/video.m3u8?token=a\\u0026quality=1';</script>"
            )
        )
    }
}
