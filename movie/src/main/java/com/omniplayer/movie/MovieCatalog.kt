package com.omniplayer.movie

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.Charset
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import java.util.concurrent.ThreadPoolExecutor
import java.io.ByteArrayOutputStream
import com.omniplayer.movie.runtime.MovieScriptRuntime
import com.omniplayer.movie.runtime.MovieExtensionProvider
import com.omniplayer.movie.runtime.MovieExtensionRuntime
import android.content.Context
import com.omniplayer.core.media.MediaHttpTimeouts

data class MovieApiProvider(
    val key: String,
    val name: String,
    val api: String,
    val configUrl: String,
    val type: Int,
    val extension: String = "",
    val javaExtensionJar: String = "",
    val headers: Map<String, String> = emptyMap(),
    val searchable: Boolean = true
) {
    fun extensionProvider() = MovieExtensionProvider(key, name, api, configUrl, extension, javaExtensionJar, headers)
}

data class MovieItem(
    val id: String,
    val title: String,
    val poster: String,
    val sourceName: String,
    val sourceUrl: String,
    val playFrom: List<String> = emptyList(),
    val playUrls: List<String> = emptyList(),
    val provider: MovieApiProvider? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val headers: Map<String, String> = emptyMap()
) {
    val recordKey: String get() = "${provider?.key ?: sourceName}|$id"
}

data class MovieMedia(val url: String, val headers: Map<String, String> = emptyMap())
data class MovieSourceCheckResult(val available: Boolean?, val message: String)

internal class UnsupportedMovieSourceException(message: String) : IllegalStateException(message)
internal data class MovieProviderDiscovery(val providers: List<MovieApiProvider>, val complete: Boolean)

internal object MovieSourceRefreshPolicy {
    fun enabledAfterCheck(wasEnabled: Boolean, available: Boolean?): Boolean = available ?: wasEnabled
}

object MovieCatalog {
    private data class ProviderCacheEntry(
        val checkedAtMs: Long,
        val providers: List<MovieApiProvider>,
        val discoveryComplete: Boolean
    )
    private val providerCache = ConcurrentHashMap<String, ProviderCacheEntry>()
    private val playbackCheckExecutor = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "movie-source-playback-check").apply { isDaemon = true }
    }
    private val extensionCallExecutor = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "movie-source-extension-call").apply { isDaemon = true }
    }
    /** Keep one process-wide limit: timed out third-party scripts must not spawn new pools per search. */
    private val providerSearchExecutor = ThreadPoolExecutor(
        FETCH_CONCURRENCY,
        FETCH_CONCURRENCY,
        0L,
        TimeUnit.MILLISECONDS,
        java.util.concurrent.LinkedBlockingQueue(),
        { runnable -> Thread(runnable, "movie-source-search").apply { isDaemon = true } }
    )

    fun providers(source: MovieSource): List<MovieApiProvider> = providers(source, forceRefresh = false)

    internal fun providers(source: MovieSource, forceRefresh: Boolean): List<MovieApiProvider> {
        val cached = providerCache[source.url]
        if (!forceRefresh && cached != null && isProviderCacheFresh(cached.checkedAtMs, cached.discoveryComplete, System.currentTimeMillis())) {
            return cached.providers
        }
        val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(PROVIDER_DISCOVERY_TIMEOUT_SECONDS)
        val discovery = runCatching {
            collectProviders(source.url, source.name, linkedSetOf(), 0, deadlineNanos)
        }.getOrElse { failure ->
            if (!cached?.providers.isNullOrEmpty()) {
                android.util.Log.w("MovieCatalog", "Source refresh failed; using cached providers", failure)
                val fallback = cached!!.copy(checkedAtMs = System.currentTimeMillis(), discoveryComplete = false)
                providerCache[source.url] = fallback
                return fallback.providers
            }
            throw failure
        }
        val discovered = discovery.providers
        val discoveryComplete = discovery.complete && System.nanoTime() < deadlineNanos
        if (discovered.isNotEmpty()) {
            // Reuse a partial provider list during the current home/search flow. Without this,
            // every fetch restarts the same 35-second recursive scan after a slow source scan.
            val now = System.currentTimeMillis()
            if (discoveryComplete) {
                providerCache[source.url] = ProviderCacheEntry(now, discovered, discoveryComplete = true)
            } else {
                // Merge partial scans and keep a previously complete directory as a fallback.
                // Transient child failures must not replace a working catalog for 15 minutes.
                val merged = (discovered + cached?.providers.orEmpty()).distinctBy { it.key }
                providerCache[source.url] = ProviderCacheEntry(now, merged, discoveryComplete = false)
                return merged
            }
        } else {
            // An empty transient result must not erase a previously usable provider directory.
            if (cached != null) {
                val fallback = cached.copy(checkedAtMs = System.currentTimeMillis(), discoveryComplete = false)
                providerCache[source.url] = fallback
                return fallback.providers
            }
        }
        return discovered
    }

    internal fun isProviderCacheFresh(checkedAtMs: Long, discoveryComplete: Boolean, nowMs: Long): Boolean {
        val ttlMs = if (discoveryComplete) PROVIDER_CACHE_TTL_MS else PARTIAL_PROVIDER_CACHE_TTL_MS
        return nowMs >= checkedAtMs && nowMs - checkedAtMs < ttlMs
    }

    internal fun cachedProviderDirectoryIsComplete(source: MovieSource): Boolean? =
        providerCache[source.url]?.discoveryComplete

    fun fetch(source: MovieSource, query: String = "", context: Context? = null): List<MovieItem> =
        fetch(
            source,
            query,
            context,
            maxRows = if (query.isBlank()) 36 else 72,
            timeoutMs = if (query.isBlank()) RECOMMENDATION_TIMEOUT_MS else FETCH_TIMEOUT_MS,
            returnAfterFirstResults = query.isBlank()
        )

    fun checkSource(source: MovieSource, context: Context? = null): MovieSourceCheckResult =
        checkSource(source, context, emptyList())

    internal fun checkSource(
        source: MovieSource,
        context: Context?,
        recentSearchQueries: List<String>
    ): MovieSourceCheckResult {
        val availableProviders = runCatching { providers(source, forceRefresh = true) }.getOrElse {
            return MovieSourceCheckResult(classifyDiscoveryFailure(it), describeFailure(it))
        }
        if (availableProviders.none { it.searchable }) {
            return MovieSourceCheckResult(false, "配置中没有可搜索的视频接口")
        }

        val failures = mutableListOf<String>()
        val recommendations = runCatching { fetch(source, "", context, maxRows = 12, timeoutMs = CHECK_TIMEOUT_MS) }
            .onFailure { failures += describeFailure(it) }
            .getOrDefault(emptyList())
        val recommendationPlayback = hasPlayableEpisodeWithinLimit(recommendations, context)
        if (recommendationPlayback == true) {
            return MovieSourceCheckResult(true, "可用 · 推荐内容和播放线路正常")
        }

        val recentQueries = recentSearchQueries.filter(String::isNotBlank).distinct().take(2)
        val usedGenericProbeQuery = recentQueries.isEmpty()
        val searchQueries = recentQueries.ifEmpty { listOf(DEFAULT_SOURCE_CHECK_QUERY) }
        var searchedRows = emptyList<MovieItem>()
        var playbackCheckUnknown = recommendationPlayback == null && recommendations.isNotEmpty()
        for (query in searchQueries) {
            val matches = runCatching {
                fetch(source, query, context, maxRows = 12, timeoutMs = CHECK_TIMEOUT_MS)
            }.onFailure { failures += describeFailure(it) }.getOrDefault(emptyList())
            if (matches.isNotEmpty()) searchedRows = (searchedRows + matches).distinctBy { it.recordKey }
            val playback = hasPlayableEpisodeWithinLimit(matches, context)
            if (playback == true) {
                return MovieSourceCheckResult(true, "可用 · 搜索结果和播放线路正常")
            }
            if (playback == null && matches.isNotEmpty()) playbackCheckUnknown = true
        }

        val detail = failures.distinct().take(2).joinToString("；")
        if (recommendations.isNotEmpty() && searchQueries.isEmpty()) {
            return MovieSourceCheckResult(null, detail.ifBlank { "首页内容已显示，搜索和播放能力待验证" })
        }
        if (recommendations.isNotEmpty() || searchedRows.isNotEmpty()) {
            if (playbackCheckUnknown || failures.isNotEmpty()) {
                return MovieSourceCheckResult(null, detail.ifBlank { "播放线路验证超时或失败，保留当前状态" })
            }
            return MovieSourceCheckResult(false, detail.ifBlank { "能搜索到内容，但没有解析出可播放线路" })
        }
        if (failures.isNotEmpty()) return MovieSourceCheckResult(null, detail)
        if (searchQueries.isNotEmpty()) {
            val emptyMessage = if (usedGenericProbeQuery) {
                "首页和自动探测关键词都没有返回影视数据；结果不足以判定接口失效，保留当前状态"
            } else {
                "首页和最近搜索词都没有返回影视数据；结果不足以判定接口失效，保留当前状态"
            }
            return MovieSourceCheckResult(null, detail.ifBlank { emptyMessage })
        }
        return MovieSourceCheckResult(null, "接口可连接，但没有首页推荐；搜索和播放能力待验证")
    }

    private fun hasPlayableEpisode(items: List<MovieItem>, context: Context?): Boolean? {
        var transientFailure = false
        var routesChecked = 0
        val checkDeadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PLAYBACK_ROUTE_CHECK_BUDGET_MS)
        for (item in playbackProbeCandidates(items)) {
            if (System.nanoTime() >= checkDeadlineNanos) return null
            val detail = try {
                details(item, context)
            } catch (error: Exception) {
                if (isTransientCheckFailure(error)) transientFailure = true
                continue
            }
            for ((line, episode) in episodes(detail)) {
                if (System.nanoTime() >= checkDeadlineNanos) return null
                if (routesChecked >= MAX_PLAYBACK_ROUTE_CHECKS) break
                routesChecked++
                val address = episode.substringAfter('|')
                try {
                    val media = resolveEpisode(detail, line, address, context)
                    when (probePlayableMedia(media.url, media.headers)) {
                        true -> return true
                        false -> Unit
                        null -> transientFailure = true
                    }
                } catch (error: Exception) {
                    if (isTransientCheckFailure(error)) transientFailure = true
                }
            }
            if (routesChecked >= MAX_PLAYBACK_ROUTE_CHECKS) break
        }
        return if (transientFailure) null else false
    }

    internal fun probePlayableMedia(address: String, headers: Map<String, String> = emptyMap()): Boolean? =
        probePlayableMedia(address, headers, hlsDepth = 0)

    private fun probePlayableMedia(address: String, headers: Map<String, String>, hlsDepth: Int): Boolean? {
        if (!address.startsWith("http://", true) && !address.startsWith("https://", true)) return false
        val connection = runCatching { MovieHttpConnection.open(address) }.getOrNull() ?: return false
        connection.connectTimeout = MEDIA_PROBE_TIMEOUT_MS
        connection.readTimeout = MEDIA_PROBE_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
        connection.setRequestProperty("Range", "bytes=0-8191")
        connection.setRequestProperty("User-Agent", "OmniPlayer/1.0")
        headers.forEach(connection::setRequestProperty)
        return try {
            val status = connection.responseCode
            when {
                status == 404 || status == 410 -> false
                status == 401 || status == 403 || status == 429 || status >= 500 -> null
                status !in 200..299 -> false
                else -> {
                    val stream = connection.inputStream
                    val bytes = stream.use {
                        val output = ByteArrayOutputStream(MAX_MEDIA_PROBE_BYTES)
                        val buffer = ByteArray(2048)
                        var total = 0
                        while (total < MAX_MEDIA_PROBE_BYTES) {
                            val count = it.read(buffer, 0, minOf(buffer.size, MAX_MEDIA_PROBE_BYTES - total))
                            if (count <= 0) break
                            output.write(buffer, 0, count)
                            total += count
                        }
                        output.toByteArray()
                    }
                    val contentType = connection.contentType.orEmpty()
                    val finalAddress = connection.url.toExternalForm()
                    if (!isPlayableMediaResponse(status, contentType, finalAddress, bytes)) {
                        false
                    } else if (isHlsPlaylist(contentType, finalAddress, bytes)) {
                        if (hlsDepth >= MAX_HLS_PROBE_DEPTH) return false
                        val resource = firstHlsResource(bytes) ?: return false
                        val resourceAddress = runCatching { URL(URL(finalAddress), resource).toExternalForm() }.getOrNull() ?: return false
                        probePlayableMedia(resourceAddress, headers, hlsDepth + 1)
                    } else {
                        true
                    }
                }
            }
        } catch (error: Exception) {
            if (isTransientCheckFailure(error)) null else false
        } finally {
            connection.disconnect()
        }
    }

    private fun isHlsPlaylist(contentType: String, address: String, body: ByteArray): Boolean =
        (address.contains(".m3u8", true) || contentType.contains("mpegurl", true)) &&
            body.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("#EXTM3U", true)

    private fun firstHlsResource(body: ByteArray): String? = body.toString(Charsets.UTF_8)
        .trimStart('\uFEFF')
        .lineSequence()
        .map(String::trim)
        .firstOrNull { it.isNotEmpty() && !it.startsWith('#') }
        ?.trim('"', '\'')
        ?.takeIf(String::isNotBlank)

    internal fun isPlayableMediaResponse(status: Int, contentType: String, address: String, body: ByteArray): Boolean {
        if (status !in 200..299 || body.isEmpty()) return false
        val sample = body.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (contentType.contains("text/html", true) || sample.startsWith("<!doctype html", true) || sample.startsWith("<html", true)) return false
        val lowerAddress = address.lowercase()
        if (lowerAddress.contains(".m3u8")) {
            return sample.startsWith("#EXTM3U", true) &&
                (sample.contains("#EXTINF", true) || sample.contains("#EXT-X-STREAM-INF", true) || sample.contains("#EXT-X-TARGETDURATION", true))
        }
        if (lowerAddress.contains(".mpd")) return sample.contains("<MPD", true) && sample.contains("<Period", true)
        if (contentType.startsWith("video/", true) || contentType.startsWith("audio/", true)) return true
        if (body.size >= 8 && body.copyOfRange(4, 8).toString(Charsets.US_ASCII) == "ftyp") return true
        if (body.size >= 4 && body[0] == 0x1a.toByte() && body[1] == 0x45.toByte() &&
            body[2] == 0xdf.toByte() && body[3] == 0xa3.toByte()) return true
        if (body.size > 188 && body[0] == 0x47.toByte() && body[188] == 0x47.toByte()) return true
        return contentType.contains("mpegurl", true) && sample.startsWith("#EXTM3U", true)
    }

    private fun isTransientCheckFailure(error: Throwable): Boolean = generateSequence(error) { it.cause }.any {
        it is java.io.IOException || it is TimeoutException || it is InterruptedException
    }

    internal fun playbackProbeCandidates(items: List<MovieItem>): List<MovieItem> {
        val groups = items.groupBy { item -> item.provider?.key ?: item.sourceUrl }
        val rowsPerProvider = groups.values.maxOfOrNull { it.size } ?: return emptyList()
        return (0 until rowsPerProvider)
            .flatMap { rowIndex -> groups.values.mapNotNull { it.getOrNull(rowIndex) } }
            .take(MAX_PLAYBACK_PROBE_ITEMS)
    }

    private fun hasPlayableEpisodeWithinLimit(items: List<MovieItem>, context: Context?): Boolean? {
        val probe = runCatching { playbackCheckExecutor.submit<Boolean?> { hasPlayableEpisode(items, context) } }
            .getOrElse { error ->
                android.util.Log.w("MovieSourceCheck", "Playback probe could not start", error)
                return null
            }
        return try {
            probe.get(PLAYBACK_CHECK_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (error: Exception) {
            probe.cancel(true)
            android.util.Log.w("MovieSourceCheck", "Playback probe timed out or failed", error)
            null
        }
    }

    internal fun fetch(
        source: MovieSource,
        query: String,
        context: Context?,
        maxRows: Int,
        timeoutMs: Long,
        returnAfterFirstResults: Boolean = false
    ): List<MovieItem> {
        // Multi-repository indexes can list slow Java extensions before lightweight CMS/JS providers.
        // Schedule stateless providers first so slow extensions cannot starve the search.
        val providers = providers(source)
            .filter { query.isBlank() || it.searchable }
            .sortedBy { provider ->
                when {
                    provider.type == 1 -> 0
                    provider.api.startsWith("csp_") -> 2
                    else -> 1
                }
            }
        require(providers.isNotEmpty()) { "接口源没有可运行的 CMS 或 TVBox JavaScript 站点" }
        val outcomes: List<Result<List<MovieItem>>> = run {
            val completedRequests = java.util.concurrent.LinkedBlockingQueue<java.util.concurrent.FutureTask<Result<List<MovieItem>>>>()
            val requests = mutableListOf<java.util.concurrent.FutureTask<Result<List<MovieItem>>>>()
            var nextProvider = 0
            var completed = 0
            val collected = mutableListOf<Result<List<MovieItem>>>()
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            var firstSearchResultAt: Long? = null
            while (System.nanoTime() < deadline && (nextProvider < providers.size || requests.isNotEmpty())) {
                while (nextProvider < providers.size && requests.size < FETCH_CONCURRENCY) {
                    val provider = providers[nextProvider++]
                    val request = object : java.util.concurrent.FutureTask<Result<List<MovieItem>>>(Callable {
                        runCatching { searchProvider(provider, query, context) }.onFailure { error ->
                            if (generateSequence(error) { it.cause }.any { it.message?.contains("getSpider") == true }) {
                                android.util.Log.w("MovieExtensionCompatibility", "Java provider ${provider.key} could not initialize", error)
                            }
                            val host = runCatching { URL(provider.api).host }.getOrNull()
                            val providerLabel = if (host.isNullOrBlank()) provider.name else "${provider.name} ($host)"
                            throw ProviderFailure(providerLabel, describeFailure(error), error)
                        }
                    }) {
                        override fun done() { completedRequests.offer(this) }
                    }
                    requests += request
                    providerSearchExecutor.execute(request)
                }
                val remaining = deadline - System.nanoTime()
                val graceRemaining = firstSearchResultAt?.let {
                    TimeUnit.MILLISECONDS.toNanos(SEARCH_RESULT_GRACE_MS) - (System.nanoTime() - it)
                }
                if (graceRemaining != null && graceRemaining <= 0L) break
                val waitNanos = graceRemaining?.let { minOf(remaining, it) } ?: remaining
                val future = completedRequests.poll(waitNanos, NANOSECONDS) ?: break
                requests.remove(future)
                completed++
                collected += runCatching { future.get() }.getOrElse { Result.failure(it) }
                if (returnAfterFirstResults && collected.lastOrNull()?.getOrNull()?.isNotEmpty() == true) break
                if (query.isNotBlank() && firstSearchResultAt == null && collected.lastOrNull()?.getOrNull()?.isNotEmpty() == true) {
                    firstSearchResultAt = System.nanoTime()
                }
                val foundCount = collected.asSequence().filter { it.isSuccess }.flatMap { it.getOrDefault(emptyList()).asSequence() }
                    .distinctBy { "${it.provider?.key ?: it.sourceUrl}|${it.id}" }.take(maxRows).count()
                if (foundCount >= maxRows) break
            }
            requests.forEach {
                it.cancel(true)
                providerSearchExecutor.remove(it)
            }
            if (nextProvider < providers.size || requests.isNotEmpty()) {
                collected += Result.failure(IllegalStateException("${providers.size - completed} 个接口响应超时或未执行"))
            }
            collected
        }
        val rows = outcomes.mapNotNull { it.getOrNull() }.flatten().distinctBy { "${it.provider?.key ?: it.sourceUrl}|${it.id}" }
        val failures = outcomes.mapNotNull { it.exceptionOrNull()?.let(::describeFailure) }.distinct()
        if (rows.isEmpty() && failures.isNotEmpty()) {
            val providerErrors = failures.take(4).joinToString("\uFF1B")
            val emptyResponses = outcomes.count { it.isSuccess }
            val diagnosis = if (emptyResponses > 0) {
                "\u672a\u641c\u7d22\u5230\u7ed3\u679c\uff0c\u90e8\u5206\u63a5\u53e3\u8bf7\u6c42\u5931\u8d25"
            } else {
                "\u6240\u6709\u63a5\u53e3\u8bf7\u6c42\u5747\u5931\u8d25"
            }
            throw IllegalStateException("$diagnosis\uFF1A$providerErrors")
        }
        return rows.take(maxRows)
    }

    fun searchProvider(provider: MovieApiProvider, query: String, context: Context? = null): List<MovieItem> {
        val response = searchProviderResponse(provider, query, context)
        val results = parseRows(response, provider)
        if (results.isNotEmpty() || !containsTransientStatus(response)) return results
        Thread.sleep(TRANSIENT_STATUS_RETRY_DELAY_MS)
        return parseRows(searchProviderResponse(provider, query, context), provider)
    }

    internal fun searchProviderResponse(provider: MovieApiProvider, query: String, context: Context? = null): String {
        fun fetchResponse(): String {
            if (provider.api.startsWith("csp_") || provider.javaExtensionJar.isNotBlank()) {
                val host = context ?: error("Java provider requires Android context")
                return if (query.isBlank()) MovieExtensionRuntime.recommendations(host, provider.extensionProvider())
                else MovieExtensionRuntime.search(host, provider.extensionProvider(), query)
            }
            if (provider.type == 3 && provider.api.substringBefore('?').endsWith(".js", true)) {
                return if (query.isBlank()) MovieScriptRuntime.recommendations(provider.extensionProvider(), context)
                else MovieScriptRuntime.search(provider.extensionProvider(), query, context)
            }
            return request(
                withQuery(provider.api, "videolist", if (query.isBlank()) emptyMap() else mapOf("wd" to query)),
                provider.headers
            )
        }

        return fetchResponse()
    }

    fun details(item: MovieItem, context: Context? = null): MovieItem {
        if (item.playUrls.any { it.isNotBlank() }) return item
        if (item.provider?.let { it.api.startsWith("csp_") || it.javaExtensionJar.isNotBlank() } == true) {
            val provider = item.provider ?: return item
            val host = context ?: error("Java provider requires Android context")
            val response = runExtensionCall { MovieExtensionRuntime.detail(host, provider.extensionProvider(), item.id) }
            val detailed = parseRows(response, provider).firstOrNull()
            return detailed ?: item
        }
        if (item.provider?.type == 3 && item.provider.api.substringBefore('?').endsWith(".js", true)) {
            val provider = item.provider
            val response = runExtensionCall { MovieScriptRuntime.detail(provider.extensionProvider(), item.id, context) }
            val detailed = parseRows(response, provider)
                .firstOrNull()
            return detailed ?: item
        }
        val address = withQuery(item.sourceUrl, "detail", mapOf("ids" to item.id))
        val provider = item.provider
        val body = request(address, provider?.headers.orEmpty())
        val detailed = if (provider == null) parseRows(body, item.sourceName, item.sourceUrl).firstOrNull()
        else parseRows(body, provider).firstOrNull()
        return detailed ?: item
    }

    fun resolveEpisode(item: MovieItem, line: String, url: String, context: Context? = null): MovieMedia {
        val headers = item.provider?.headers.orEmpty()
        if (isMediaAddress(url)) return MovieMedia(url, headers)
        if (item.provider?.let { it.api.startsWith("csp_") || it.javaExtensionJar.isNotBlank() } == true) {
            val provider = item.provider ?: return MovieMedia(url)
            val host = context ?: error("Java provider requires Android context")
            val response = runCatching {
                runExtensionCall { MovieExtensionRuntime.player(host, provider.extensionProvider(), line, url) }
            }.getOrElse { return resolveEmbeddedMedia(url, headers) }
            return parseMediaResponse(response, url)
        }
        val provider = item.provider?.takeIf { it.type == 3 && it.api.substringBefore('?').endsWith(".js", true) }
        if (provider != null) {
            val response = runCatching {
                runExtensionCall { MovieScriptRuntime.player(provider.extensionProvider(), line, url, context) }
            }.getOrElse { return resolveEmbeddedMedia(url, headers) }
            return parseMediaResponse(response, url)
        }
        return resolveEmbeddedMedia(url, headers)
    }

    private fun resolveEmbeddedMedia(address: String, headers: Map<String, String>): MovieMedia {
        if (isMediaAddress(address)) return MovieMedia(address, headers)
        val page = runCatching { readPlaybackPage(address, headers) }.getOrNull() ?: return MovieMedia(address, headers)
        val mediaAddress = extractEmbeddedMediaAddress(address, page.body) ?: return MovieMedia(address, headers)
        val playbackHeaders = headers.toMutableMap()
        if (playbackHeaders.keys.none { it.equals("Referer", ignoreCase = true) }) {
            playbackHeaders["Referer"] = page.finalAddress
        }
        return MovieMedia(mediaAddress, playbackHeaders)
    }

    private data class PlaybackPage(val finalAddress: String, val body: String)

    private fun readPlaybackPage(address: String, headers: Map<String, String>, redirectsRemaining: Int = MAX_REDIRECTS): PlaybackPage? {
        val connection = MovieHttpConnection.open(address)
        connection.connectTimeout = MediaHttpTimeouts.CONNECT_TIMEOUT_MS
        connection.readTimeout = MediaHttpTimeouts.READ_TIMEOUT_MS
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", "OmniPlayer/1.0")
        headers.forEach(connection::setRequestProperty)
        val requestStartedAt = android.os.SystemClock.elapsedRealtime()
        return try {
            val status = connection.responseCode
            android.util.Log.i(
                "MoviePlaybackResolve",
                "response host=${safeHost(connection.url.toExternalForm())} status=$status headersMs=${android.os.SystemClock.elapsedRealtime() - requestStartedAt}"
            )
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")?.takeIf(String::isNotBlank) ?: return null
                if (redirectsRemaining <= 0) return null
                val nextAddress = URL(URL(address), location).toExternalForm()
                connection.disconnect()
                return readPlaybackPage(nextAddress, headers, redirectsRemaining - 1)
            }
            if (status !in 200..299 || !connection.contentType.orEmpty().contains("html", ignoreCase = true)) {
                return null
            }
            val charset = Regex("(?i)charset=([^;\\s]+)").find(connection.contentType.orEmpty())
                ?.groupValues?.getOrNull(1)?.trim('"', '\'')?.let { runCatching { Charset.forName(it) }.getOrNull() }
                ?: Charsets.UTF_8
            val body = connection.inputStream.bufferedReader(charset).use { reader ->
                val result = StringBuilder()
                val buffer = CharArray(4096)
                var remaining = MAX_PLAYBACK_PAGE_CHARS
                while (remaining > 0) {
                    val count = reader.read(buffer, 0, minOf(buffer.size, remaining))
                    if (count < 0) break
                    result.append(buffer, 0, count)
                    remaining -= count
                }
                result.toString()
            }
            PlaybackPage(connection.url.toExternalForm(), body)
        } catch (error: java.io.IOException) {
            android.util.Log.w(
                "MoviePlaybackResolve",
                "request-failed host=${safeHost(address)} cause=${error.javaClass.simpleName}"
            )
            throw error
        } finally { connection.disconnect() }
    }

    private fun safeHost(address: String): String = runCatching { URL(address).host }.getOrDefault("")

    internal fun extractEmbeddedMediaAddress(pageAddress: String, body: String): String? =
        QUOTED_VALUE_PATTERN.findAll(body)
            .mapNotNull { it.groupValues.getOrNull(1)?.replace("\\/", "/")?.replace("\\u0026", "&", true) }
            .firstOrNull { isMediaAddress(it) }
            ?.let { runCatching { URL(URL(pageAddress), it).toExternalForm() }.getOrNull() }

    private fun isMediaAddress(address: String): Boolean = MEDIA_EXTENSION_PATTERN.containsMatchIn(address)

    fun episodes(item: MovieItem): List<Pair<String, String>> = item.playFrom.zip(item.playUrls).flatMap { (line, from) ->
        from.split("#").mapNotNull { part ->
            val split = part.split("$", limit = 2)
            if (split.size == 2 && split[1].isNotBlank()) split[0].ifBlank { "正片" } to split[1] else null
        }.map { (name, url) -> line to "$name|$url" }
    }

    internal fun parseRows(body: String, name: String, endpoint: String): List<MovieItem> = parseRows(
        body,
        MovieApiProvider(name, name, endpoint, endpoint, type = 1)
    )

    internal fun parseRows(body: String, provider: MovieApiProvider): List<MovieItem> {
        val trimmed = unwrapJsonPayload(body.trimStart('\uFEFF').trim())
        val parsed = runCatching { JSONTokener(trimmed).nextValue() }.getOrNull()
        val root = parsed as? JSONObject
        val nestedRows = findMovieRows(parsed)
        val apiError = root?.optString("error").orEmpty().trim()
        if (nestedRows == null && apiError.isNotBlank() && apiError !in setOf("0", "false")) {
            throw IllegalStateException("接口返回错误：$apiError")
        }
        val rows = when {
            nestedRows != null -> nestedRows
            root != null && hasRowIdentity(root) -> JSONArray().put(root)
            else -> JSONArray()
        }
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = firstTextDeep(row, "vod_id", "id", "url", "vodId", "vodid", "video_id", "videoId", "movie_id", "media_id", "mediaId", "item_id", "itemId", "uuid")
            val title = firstTextDeep(row, "vod_name", "name", "title", "vodName", "vod_title", "video_name", "videoName", "movie_name", "media_name", "mediaName", "item_name", "itemName", "label")
            if (id.isBlank() || title.isBlank() || isTransientStatusTitle(title)) return@mapNotNull null
            val playUrls = fieldList(row, "vod_play_url", "play_url", "playurl", "playUrl", "vod_play_urls", "play_urls", "playUrls", "streams", "episodes")
            val playFrom = fieldList(row, "vod_play_from", "play_from", "playfrom", "playFrom", "source_names", "sourceNames")
            MovieItem(
                id, title, firstText(row, "vod_pic", "pic", "pic_url", "img", "cover", "cover_url", "poster"), provider.name, provider.api,
                playFrom.ifEmpty { if (playUrls.isEmpty()) emptyList() else listOf("默认线路") },
                playUrls, provider
            )
        }
    }

    private fun fieldList(row: JSONObject, vararg keys: String): List<String> {
        return fieldList(row, 0, *keys)
    }

    private fun fieldList(row: JSONObject, depth: Int, vararg keys: String): List<String> {
        val value = keys.asSequence().mapNotNull(row::opt).firstOrNull { candidate ->
            when (candidate) {
                is JSONArray -> candidate.length() > 0
                is JSONObject -> candidate.length() > 0
                else -> candidate.toString().isNotBlank() && candidate.toString() != "null"
            }
        }
        if (value == null) {
            if (depth >= MAX_ROW_FIELD_DEPTH) return emptyList()
            return row.keys().asSequence().mapNotNull { row.opt(it) as? JSONObject }
                .map { nested -> fieldList(nested, depth + 1, *keys) }
                .firstOrNull { it.isNotEmpty() }.orEmpty()
        }
        return when (value) {
            is JSONArray -> (0 until value.length()).mapNotNull { index -> value.opt(index).playbackText() }
            is JSONObject -> value.keys().asSequence().mapNotNull { key ->
                val entry = value.opt(key).playbackText() ?: return@mapNotNull null
                if (entry.contains('$') || entry.contains('#')) entry else "$key\$$entry"
            }.toList()
            else -> value.toString().split("$$$").map(String::trim).filter(String::isNotBlank)
        }
    }

    private fun Any?.scalarText(): String? = when (this) {
        null, JSONObject.NULL -> null
        is JSONObject, is JSONArray -> toString()
        else -> toString().takeIf(String::isNotBlank)
    }

    private fun Any?.playbackText(): String? = when (this) {
        is JSONObject -> {
            val name = firstText(this, "name", "title", "label", "episode", "vod_name")
            val address = firstText(this, "url", "playUrl", "play_url", "src", "link", "path")
            when {
                address.isNotBlank() -> "${name.ifBlank { "正片" }}\$$address"
                else -> scalarText()
            }
        }
        is JSONArray -> (0 until length()).mapNotNull { opt(it).playbackText() }.joinToString("#").ifBlank { null }
        else -> scalarText()
    }

    private fun findMovieRows(value: Any?, depth: Int = 0): JSONArray? {
        if (depth > 5) return null
        return when (value) {
            is JSONArray -> if (hasMovieRows(value)) value else
                (0 until value.length()).asSequence().mapNotNull(value::opt).firstNotNullOfOrNull { findMovieRows(it, depth + 1) }
            is String -> runCatching { JSONTokener(value.trim()).nextValue() }
                .getOrNull()?.let { findMovieRows(it, depth + 1) }
            is JSONObject -> {
                if (hasRowIdentity(value)) return JSONArray().put(value)
                val rowKeys = arrayOf("list", "vod_list", "video_list", "movie_list", "videos", "vods", "results", "items", "records", "data", "result", "payload", "response", "content")
                val preferred = firstArray(value, *rowKeys)
                if (preferred?.let(::hasMovieRows) == true) preferred
                else {
                    val arrays = value.keys().asSequence().mapNotNull(value::optJSONArray).firstOrNull(::hasMovieRows)
                    arrays ?: sequenceOf("data", "result", "payload", "response", "content")
                        .mapNotNull(value::opt)
                        .firstNotNullOfOrNull { findMovieRows(it, depth + 1) }
                        ?: value.keys().asSequence().mapNotNull(value::opt)
                            .firstNotNullOfOrNull { findMovieRows(it, depth + 1) }
                }
            }
            else -> null
        }
    }

    private fun hasMovieRows(rows: JSONArray): Boolean =
        (0 until rows.length()).any { index -> rows.optJSONObject(index)?.let(::hasRowIdentity) == true }

    private fun unwrapJsonPayload(value: String): String {
        var payload = value
        repeat(3) {
            val root = parseJsonObject(payload) ?: return payload
            val nested = sequenceOf("data", "result", "list")
                .mapNotNull(root::opt)
                .firstOrNull { it is String && (it.trimStart().startsWith("{") || it.trimStart().startsWith("[")) }
                as? String ?: return payload
            payload = nested.trimStart('\uFEFF').trim()
        }
        return payload
    }

    private fun firstArray(objectValue: JSONObject, vararg keys: String): JSONArray? =
        keys.firstNotNullOfOrNull(objectValue::optJSONArray)

    private fun firstText(objectValue: JSONObject, vararg keys: String): String =
        keys.asSequence().map { objectValue.optString(it).trim() }
            .firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()

    private fun firstTextDeep(objectValue: JSONObject, vararg keys: String): String {
        return firstTextDeep(objectValue, 0, *keys)
    }

    private fun firstTextDeep(objectValue: JSONObject, depth: Int, vararg keys: String): String {
        val direct = firstText(objectValue, *keys)
        if (direct.isNotBlank() || depth >= MAX_ROW_FIELD_DEPTH) return direct
        return objectValue.keys().asSequence().mapNotNull { objectValue.opt(it) as? JSONObject }
            .mapNotNull { nested -> firstTextDeep(nested, depth + 1, *keys).takeIf(String::isNotBlank) }
            .firstOrNull().orEmpty()
    }

    private fun hasRowIdentity(objectValue: JSONObject): Boolean =
        firstTextDeep(objectValue, "vod_id", "id", "url", "vodId", "video_id", "videoId", "movie_id", "media_id", "mediaId", "item_id", "itemId", "uuid").isNotBlank() &&
            firstTextDeep(objectValue, "vod_name", "name", "title", "vodName", "vod_title", "video_name", "videoName", "movie_name", "media_name", "mediaName", "item_name", "itemName", "label").isNotBlank()

    internal fun parseConfiguredProvider(
        site: JSONObject,
        baseUrl: String,
        sourceName: String,
        spiderSpec: String
    ): MovieApiProvider? {
        val type = site.optInt("type", 1)
        val api = site.optString("api")
        if (type !in setOf(1, 3) || api.isBlank()) return null
        val configuredJar = spiderSpec.takeIf {
            type == 3 && api.startsWith("csp_") && isExtensionArtifactSpec(it)
        }.orEmpty()
        val jarUrl = configuredJar.takeIf(String::isNotBlank)?.let { spec ->
            val parts = spec.split(';')
            val extensionUrl = if (parts.first().startsWith("http://", true) || parts.first().startsWith("https://", true)) {
                parts.first()
            } else resolve(baseUrl, parts.first())
            extensionUrl + if (parts.size > 1) ";" + parts.drop(1).joinToString(";") else ""
        }.orEmpty()
        if (type == 3 && !api.startsWith("csp_") && !api.substringBefore('?').endsWith(".js", true)) return null
        val name = site.optString("name").ifBlank { sourceName }
        val headers = site.optJSONObject("headers")?.let { json ->
            json.keys().asSequence().associateWith { json.optString(it) }
        }.orEmpty()
        return MovieApiProvider(
            key = site.optString("key").ifBlank { "${baseUrl.hashCode()}-${site.optString("name").hashCode()}" },
            name = name,
            api = if (api.startsWith("csp_")) api else resolve(baseUrl, api),
            configUrl = baseUrl,
            type = type,
            extension = site.opt("ext")?.takeIf { type == 3 }?.let { ext ->
                when (ext) {
                    is JSONObject, is JSONArray -> ext.toString()
                    else -> ext.toString().let { value ->
                        if (value.startsWith("./") || value.startsWith("../")) resolve(baseUrl, value) else value
                    }
                }
            }.orEmpty(),
            javaExtensionJar = jarUrl,
            headers = headers,
            searchable = type != 3 || isSearchable(site.opt("searchable"))
        )
    }

    // TVBox feeds use booleans, numbers, or strings here; optInt silently rejects boolean true.
    private fun isSearchable(value: Any?): Boolean = when (value) {
        null, JSONObject.NULL -> true
        is Boolean -> value
        is Number -> value.toDouble() != 0.0
        is String -> when (value.trim().lowercase(java.util.Locale.ROOT)) {
            "0", "false", "no", "off" -> false
            "1", "true", "yes", "on" -> true
            else -> value.trim().toDoubleOrNull()?.let { it != 0.0 } ?: true
        }
        else -> true
    }

    private fun isExtensionArtifactSpec(spec: String): Boolean =
        spec.substringBefore(';').trim().isNotBlank()

    private fun containsTransientStatus(response: String): Boolean =
        TRANSIENT_STATUS_MARKERS.any { response.contains(it, ignoreCase = true) }

    private fun <T> runExtensionCall(call: () -> T): T {
        val future = extensionCallExecutor.submit(Callable(call))
        return try {
            future.get(EXTENSION_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (error: TimeoutException) {
            future.cancel(true)
            throw IllegalStateException("接口扩展响应超时", error)
        }
    }

    private fun isTransientStatusTitle(title: String): Boolean =
        TRANSIENT_STATUS_MARKERS.any { title.contains(it, ignoreCase = true) }

    internal fun discoverProviders(address: String, sourceName: String, timeoutMs: Long): MovieProviderDiscovery =
        collectProviders(
            address,
            sourceName,
            LinkedHashSet(),
            0,
            System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1))
        )

    private fun collectProviders(
        address: String,
        sourceName: String,
        visited: MutableSet<String>,
        depth: Int,
        deadlineNanos: Long,
        parallelChildren: Boolean = true
    ): MovieProviderDiscovery {
        if (System.nanoTime() >= deadlineNanos || depth > 3) {
            return MovieProviderDiscovery(emptyList(), complete = false)
        }
        when (claimProviderDiscoveryVisit(visited, address)) {
            ProviderVisitClaim.DUPLICATE -> return MovieProviderDiscovery(emptyList(), complete = true)
            ProviderVisitClaim.LIMIT_REACHED -> return MovieProviderDiscovery(emptyList(), complete = false)
            ProviderVisitClaim.NEW -> Unit
        }
        val configBody = request(address, deadlineNanos)
        val root = parseConfigObject(configBody)
            ?: throw UnsupportedMovieSourceException("\u63a5\u53e3\u6e90\u672a\u8fd4\u56de\u6709\u6548 TVBox \u914d\u7f6e\u6216 JSON \u63a5\u53e3\u6570\u636e")
        val data = root.opt("data").asJsonObject()
        val sites = root.optJSONArray("sites") ?: root.opt("sites").asJsonArray()
            ?: data?.optJSONArray("sites") ?: data?.opt("sites").asJsonArray()
        if (sites != null) {
            val providers = (0 until sites.length()).mapNotNull { sites.opt(it).asJsonObject() }
                .mapNotNull { parseConfiguredProvider(it, address, sourceName, root.optString("spider")) }
                .distinctBy { it.key }
            val truncated = providers.size > MAX_DISCOVERED_PROVIDERS
            return MovieProviderDiscovery(providers.take(MAX_DISCOVERED_PROVIDERS), complete = !truncated)
        }
        val urls = root.optJSONArray("urls") ?: root.opt("urls").asJsonArray()
            ?: data?.optJSONArray("urls") ?: data?.opt("urls").asJsonArray()
        if (urls != null) {
            val children = (0 until urls.length()).mapNotNull { index ->
                val entry = urls.opt(index)
                val child = when (entry) {
                    is JSONObject -> entry.optString("url")
                    is String -> entry
                    else -> ""
                }
                child.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            }
            val selectedChildren = children.take(MAX_CHILD_SOURCE_CONFIGS)
            val childOutcomes: List<Result<MovieProviderDiscovery>> = if (parallelChildren && selectedChildren.size > 1) {
                val childExecutor = Executors.newFixedThreadPool(minOf(4, selectedChildren.size))
                try {
                    val calls = selectedChildren.map { child ->
                        Callable {
                            runCatching { collectProviders(child, sourceName, visited, depth + 1, deadlineNanos, parallelChildren = false) }
                        }
                    }
                    val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()).coerceAtLeast(0)
                    childExecutor.invokeAll(calls, remainingMs, TimeUnit.MILLISECONDS).map { future ->
                        runCatching { future.get() }.getOrElse { Result.failure(it) }
                    }
                } finally {
                    childExecutor.shutdownNow()
                }
            } else {
                val results = mutableListOf<Result<MovieProviderDiscovery>>()
                for (child in selectedChildren) {
                    if (System.nanoTime() >= deadlineNanos) break
                    results += runCatching { collectProviders(child, sourceName, visited, depth + 1, deadlineNanos, parallelChildren = false) }
                }
                results
            }
            val groups = childOutcomes.mapNotNull { it.getOrNull()?.providers?.takeIf { providers -> providers.isNotEmpty() } }
            if (groups.isEmpty()) {
                val failures = childOutcomes.mapNotNull { it.exceptionOrNull() }
                val retryableFailure = failures.firstOrNull { classifyDiscoveryFailure(it) == null }
                if (retryableFailure != null) throw retryableFailure
                if (failures.isNotEmpty()) throw failures.first()
                if (System.nanoTime() >= deadlineNanos) throw java.io.IOException("Movie source discovery timed out")
                throw UnsupportedMovieSourceException("Movie source has no valid child API configuration")
            }
            val maxProvidersInChild = groups.maxOfOrNull { it.size } ?: return MovieProviderDiscovery(emptyList(), complete = false)
            val flattened = (0 until maxProvidersInChild).asSequence()
                .flatMap { index -> groups.asSequence().mapNotNull { it.getOrNull(index) } }
                .distinctBy(MovieApiProvider::key)
                .take(MAX_DISCOVERED_PROVIDERS + 1)
                .toList()
            val truncated = flattened.size > MAX_DISCOVERED_PROVIDERS
            val allChildrenComplete = children.size == urls.length() && selectedChildren.size == children.size &&
                childOutcomes.size == selectedChildren.size && childOutcomes.all { outcome ->
                    outcome.getOrNull()?.complete == true
                }
            return MovieProviderDiscovery(
                flattened.take(MAX_DISCOVERED_PROVIDERS),
                complete = allChildrenComplete && !truncated
            )
        }
        return MovieProviderDiscovery(listOf(MovieApiProvider(sourceName, sourceName, address, address, type = 1)), complete = true)
    }

    private fun claimProviderDiscoveryVisit(visited: MutableSet<String>, address: String): ProviderVisitClaim =
        synchronized(visited) {
            when {
                address in visited -> ProviderVisitClaim.DUPLICATE
                visited.size >= MAX_CONFIG_DISCOVERY_VISITS -> ProviderVisitClaim.LIMIT_REACHED
                else -> {
                    visited.add(address)
                    ProviderVisitClaim.NEW
                }
            }
        }

    private enum class ProviderVisitClaim { NEW, DUPLICATE, LIMIT_REACHED }

    private fun resolve(base: String, value: String): String = when {
        value.startsWith("http://", true) || value.startsWith("https://", true) -> value
        else -> URL(URL(base), value).toExternalForm()
    }

    private fun request(address: String, headers: Map<String, String> = emptyMap()): String =
        request(address, headers, MAX_REDIRECTS, null)

    private fun request(address: String, deadlineNanos: Long): String =
        request(address, emptyMap(), MAX_REDIRECTS, deadlineNanos)

    private fun request(address: String, headers: Map<String, String>, redirectsRemaining: Int): String {
        return request(address, headers, redirectsRemaining, null)
    }

    private fun request(address: String, headers: Map<String, String>, redirectsRemaining: Int, deadlineNanos: Long?): String {
        var lastFailure: java.io.IOException? = null
        for (attempt in 0 until REQUEST_ATTEMPTS) {
            try {
                return requestOnce(address, headers, redirectsRemaining, deadlineNanos)
            } catch (error: java.io.IOException) {
                lastFailure = error
                if (attempt + 1 >= REQUEST_ATTEMPTS) throw error
                val remainingMs = deadlineNanos?.let {
                    TimeUnit.NANOSECONDS.toMillis(it - System.nanoTime()).coerceAtLeast(0)
                }
                if (remainingMs != null && remainingMs <= REQUEST_RETRY_DELAY_MS) throw error
                val delayMs = remainingMs?.let { minOf(REQUEST_RETRY_DELAY_MS, it) } ?: REQUEST_RETRY_DELAY_MS
                try { Thread.sleep(delayMs) }
                catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.IOException("Movie source request retry interrupted", interrupted)
                }
            }
        }
        throw lastFailure ?: java.io.IOException("Movie source request failed")
    }

    private fun requestOnce(address: String, headers: Map<String, String>, redirectsRemaining: Int, deadlineNanos: Long?): String {
        val remainingMs = deadlineNanos?.let { TimeUnit.NANOSECONDS.toMillis(it - System.nanoTime()).coerceAtLeast(0) }
            ?: MediaHttpTimeouts.READ_TIMEOUT_MS.toLong()
        require(remainingMs > 0) { "Movie source discovery timed out" }
        val connection = MovieHttpConnection.open(address)
        connection.connectTimeout = minOf(MediaHttpTimeouts.CONNECT_TIMEOUT_MS.toLong(), remainingMs).toInt()
        connection.readTimeout = minOf(MediaHttpTimeouts.READ_TIMEOUT_MS.toLong(), remainingMs).toInt()
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", "OmniPlayer/1.0")
        headers.forEach(connection::setRequestProperty)
        return try {
            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")?.takeIf(String::isNotBlank)
                    ?: error("Movie source HTTP $status response omitted Location")
                require(redirectsRemaining > 0) { "Movie source exceeded redirect limit" }
                val nextAddress = URL(URL(address), location).toExternalForm()
                connection.disconnect()
                return request(nextAddress, headers, redirectsRemaining - 1, deadlineNanos)
            }
            if (status == 408 || status == 425 || status == 429 || status in 500..599) {
                throw java.io.IOException("Movie source returned retryable HTTP $status")
            }
            require(status in 200..299) { "Movie source returned HTTP $status" }
            val charset = Regex("(?i)charset=([^;\\s]+)").find(connection.contentType.orEmpty())
                ?.groupValues?.getOrNull(1)?.trim('"', '\'')?.let { runCatching { Charset.forName(it) }.getOrNull() }
                ?: Charsets.UTF_8
            connection.inputStream.bufferedReader(charset).use { reader ->
                val result = StringBuilder()
                val buffer = CharArray(8192)
                var remaining = 8 * 1024 * 1024
                while (remaining > 0) {
                    require(deadlineNanos == null || System.nanoTime() < deadlineNanos) { "Movie source discovery timed out" }
                    val count = reader.read(buffer, 0, minOf(buffer.size, remaining))
                    if (count < 0) break
                    result.append(buffer, 0, count)
                    remaining -= count
                }
                result.toString()
            }
        } finally { connection.disconnect() }
    }

    internal fun normalizeConfig(body: String): String = body.trimStart('\uFEFF').lineSequence()
        .filterNot { line ->
            val comment = line.trimStart()
            comment.startsWith("//") || comment.startsWith("#")
        }
        .joinToString("\n")

    internal fun parseConfigObject(body: String): JSONObject? = parseConfigObject(body, 0)

    private fun parseConfigObject(body: String, depth: Int): JSONObject? {
        if (depth > 4) return null
        var payload: Any? = runCatching { JSONTokener(normalizeConfig(body).trim()).nextValue() }.getOrNull()
        repeat(3) {
            payload = when (val current = payload) {
                is JSONObject -> {
                    if (!current.has("sites") && !current.has("urls")) {
                        val encodedData = current.opt("data") as? String
                        val nested = encodedData?.let { parseConfigObject(it, depth + 1) }
                        if (nested != null && (nested.has("sites") || nested.has("urls"))) return nested
                    }
                    return current
                }
                is JSONArray -> return JSONObject().put("urls", current)
                is String -> runCatching { JSONTokener(normalizeConfig(current).trim()).nextValue() }.getOrNull()
                else -> return null
            }
        }
        return payload as? JSONObject
    }

    private fun parseJsonObject(value: String): JSONObject? = when (val parsed = runCatching { JSONTokener(value.trim()).nextValue() }.getOrNull()) {
        is JSONObject -> parsed
        is String -> runCatching { JSONTokener(parsed.trim()).nextValue() as? JSONObject }.getOrNull()
        else -> null
    }

    private fun Any?.asJsonObject(): JSONObject? = when (this) {
        is JSONObject -> this
        is String -> parseJsonObject(this)
        else -> null
    }

    private fun Any?.asJsonArray(): JSONArray? = when (this) {
        is JSONArray -> this
        is String -> runCatching { JSONTokener(this.trim()).nextValue() as? JSONArray }.getOrNull()
        else -> null
    }

    internal fun parseMediaResponse(response: String, fallbackUrl: String): MovieMedia {
        val raw = response.trim().trim('"')
        if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) return MovieMedia(raw)
        val payload = runCatching { JSONTokener(response.trim()).nextValue() }.getOrNull()
        val root = when (payload) {
            is JSONObject -> payload
            is String -> parseJsonObject(payload)
            else -> null
        }
        if (root == null) {
            val address = (payload as? String)?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            return MovieMedia(address ?: fallbackUrl)
        }
        val headers = (root.opt("header") ?: root.opt("headers")).asJsonObject()
        val parsedHeaders = headers?.keys()?.asSequence()?.associateWith(headers::optString).orEmpty()
        val address = root.optString("url").takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        return MovieMedia(address ?: fallbackUrl, parsedHeaders)
    }

    internal fun withQuery(endpoint: String, action: String, values: Map<String, String>): String {
        val base = endpoint.substringBefore('?')
        val query = endpoint.substringAfter('?', "").split('&')
            .filter { it.isNotBlank() && !it.substringBefore('=').equals("ac", true) }
        return (query + listOf("ac=$action") + values.map { (key, value) -> "$key=${enc(value)}" })
            .takeIf { it.isNotEmpty() }?.joinToString("&")?.let { "$base?$it" } ?: base
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun describeFailure(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        chain.filterIsInstance<ProviderFailure>().firstOrNull()?.let { return it.message.orEmpty() }
        val root = chain.last()
        return when (root) {
            is UnknownHostException -> "域名解析失败"
            is SocketTimeoutException -> "接口响应超时"
            is ConnectException, is SocketException -> "服务器连接失败"
            else -> root.message?.lineSequence()?.firstOrNull()?.take(100).orEmpty().ifBlank { root.javaClass.simpleName }
        }
    }

    private fun classifyDiscoveryFailure(error: Throwable): Boolean? {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        if (chain.any { it is UnsupportedMovieSourceException }) return false
        if (chain.any {
                it is java.io.IOException || it is TimeoutException || it is UnknownHostException ||
                    it is SocketTimeoutException || it is ConnectException || it is SocketException
            }
        ) return null
        val message = chain.joinToString(" ") { it.message.orEmpty() }
        val status = Regex("Movie source returned HTTP (\\d{3})", RegexOption.IGNORE_CASE)
            .find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return when {
            status == 404 || status == 410 -> false
            else -> null
        }
    }

    private class ProviderFailure(name: String, reason: String, cause: Throwable) : IllegalStateException("$name：$reason", cause)

    private const val PROVIDER_CACHE_TTL_MS = 15 * 60 * 1000L
    private const val PARTIAL_PROVIDER_CACHE_TTL_MS = 30 * 1000L
    private const val PROVIDER_DISCOVERY_TIMEOUT_SECONDS = 35L
    // Bundled TVBox catalogs can contain hundreds of sites; keep only a safety ceiling for malformed feeds.
    private const val MAX_DISCOVERED_PROVIDERS = 1_024
    private const val MAX_CHILD_SOURCE_CONFIGS = 64
    private const val MAX_CONFIG_DISCOVERY_VISITS = 256
    private const val EXTENSION_CALL_TIMEOUT_MS = 45_000L
    private const val FETCH_TIMEOUT_MS = 45_000L
    private const val RECOMMENDATION_TIMEOUT_MS = 25_000L
    private const val SEARCH_RESULT_GRACE_MS = 2_500L
    private const val FETCH_CONCURRENCY = 6
    private const val TRANSIENT_STATUS_RETRY_DELAY_MS = 250L
    private const val REQUEST_RETRY_DELAY_MS = 250L
    private const val REQUEST_ATTEMPTS = 2
    private val TRANSIENT_STATUS_MARKERS = listOf("加载中", "请稍候", "请等待", "初始化中")
    private const val MAX_PLAYBACK_PAGE_CHARS = 256 * 1024
    private val QUOTED_VALUE_PATTERN = Regex("""["']([^"']+)["']""")
    private val MEDIA_EXTENSION_PATTERN = Regex("""(?i)\.(?:m3u8|mpd|mp4|m4v|mkv|webm|flv|ts|mov|wmv|avi|mp3|aac)(?:$|[?#&])""")
    private const val CHECK_TIMEOUT_MS = 10_000L
    private const val DEFAULT_SOURCE_CHECK_QUERY = "电影"
    private const val PLAYBACK_CHECK_TIMEOUT_MS = 30_000L
    private const val PLAYBACK_ROUTE_CHECK_BUDGET_MS = 25_000L
    private const val MAX_PLAYBACK_PROBE_ITEMS = 12
    private const val MAX_PLAYBACK_ROUTE_CHECKS = 36
    private const val MAX_ROW_FIELD_DEPTH = 8
    private const val MEDIA_PROBE_TIMEOUT_MS = 4_000
    private const val MAX_MEDIA_PROBE_BYTES = 8 * 1024
    private const val MAX_HLS_PROBE_DEPTH = 2
    private const val MAX_REDIRECTS = 5
}
