package com.omniplayer.movie

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import com.omniplayer.movie.runtime.TvBoxJsRuntime
import com.omniplayer.movie.runtime.TvBoxScriptProvider
import com.omniplayer.movie.runtime.TvBoxJavaSpiderRuntime
import android.content.Context

data class MovieApiProvider(
    val key: String,
    val name: String,
    val api: String,
    val configUrl: String,
    val type: Int,
    val extension: String = "",
    val spider: String = "",
    val headers: Map<String, String> = emptyMap(),
    val searchable: Boolean = true
) {
    fun scriptProvider() = TvBoxScriptProvider(key, name, api, configUrl, extension, spider, headers)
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
data class MovieSourceCheckResult(val available: Boolean, val message: String)

object MovieCatalog {
    private data class ProviderCacheEntry(val checkedAtMs: Long, val providers: List<MovieApiProvider>)
    private val providerCache = ConcurrentHashMap<String, ProviderCacheEntry>()

    fun providers(source: MovieSource): List<MovieApiProvider> {
        val cached = providerCache[source.url]
        if (cached != null && System.currentTimeMillis() - cached.checkedAtMs < PROVIDER_CACHE_TTL_MS) return cached.providers
        return collectProviders(source.url, source.name, linkedSetOf(), 0).take(64).also { providers ->
            providerCache[source.url] = ProviderCacheEntry(System.currentTimeMillis(), providers)
        }
    }

    fun fetch(source: MovieSource, query: String = "", context: Context? = null): List<MovieItem> =
        fetch(
            source,
            query,
            context,
            maxRows = if (query.isBlank()) 36 else 72,
            timeoutMs = if (query.isBlank()) RECOMMENDATION_TIMEOUT_MS else FETCH_TIMEOUT_MS,
            returnAfterFirstResults = query.isBlank()
        )

    fun checkSource(source: MovieSource, context: Context? = null): MovieSourceCheckResult {
        val availableProviders = runCatching { providers(source) }.getOrElse {
            return MovieSourceCheckResult(false, describeFailure(it))
        }
        if (availableProviders.none { it.searchable }) {
            return MovieSourceCheckResult(false, "配置中没有可搜索的视频接口")
        }

        val failures = mutableListOf<String>()
        val recommendations = runCatching { fetch(source, "", context, maxRows = 12, timeoutMs = CHECK_TIMEOUT_MS) }
            .onFailure { failures += describeFailure(it) }
            .getOrDefault(emptyList())
        if (hasPlayableEpisode(recommendations, context)) {
            return MovieSourceCheckResult(true, "可用 · 推荐内容和播放线路正常")
        }

        val results = runCatching { fetch(source, CHECK_KEYWORD, context, maxRows = 12, timeoutMs = CHECK_TIMEOUT_MS) }
            .onFailure { failures += describeFailure(it) }
            .getOrDefault(emptyList())
        if (hasPlayableEpisode(results, context)) {
            return MovieSourceCheckResult(true, "可用 · 搜索内容和播放线路正常")
        }

        val detail = failures.distinct().take(2).joinToString("；")
        val hasResults = recommendations.isNotEmpty() || results.isNotEmpty()
        return MovieSourceCheckResult(false, detail.ifBlank {
            if (hasResults) "能搜索到内容，但没有解析出可播放线路" else "接口有响应，但没有可解析的影视数据"
        })
    }

    private fun hasPlayableEpisode(items: List<MovieItem>, context: Context?): Boolean = items.take(4).any { item ->
        val detail = runCatching { details(item, context) }.getOrNull() ?: return@any false
        episodes(detail).take(3).any { (line, episode) ->
            val address = episode.substringAfter('|')
            runCatching { resolveEpisode(detail, line, address, context).url }
                .getOrNull()?.startsWith("http", true) == true
        }
    }

    private fun fetch(
        source: MovieSource,
        query: String,
        context: Context?,
        maxRows: Int,
        timeoutMs: Long,
        returnAfterFirstResults: Boolean = false
    ): List<MovieItem> {
        // Multi-repository indexes often put stale Java spiders before their working CMS/JS sites.
        // Schedule the simpler, stateless providers first so slow spiders cannot starve the search.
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
        val executor = Executors.newFixedThreadPool(minOf(providers.size, FETCH_CONCURRENCY))
        val outcomes: List<Result<List<MovieItem>>> = try {
            val completion = ExecutorCompletionService<Result<List<MovieItem>>>(executor)
            val requests = providers.map { provider -> completion.submit(Callable {
                runCatching { searchProvider(provider, query, context) }.onFailure { error ->
                    throw ProviderFailure(provider.name, describeFailure(error), error)
                }
            }) }
            val collected = mutableListOf<Result<List<MovieItem>>>()
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            var completed = 0
            while (completed < requests.size && System.nanoTime() < deadline) {
                val remaining = deadline - System.nanoTime()
                val future = completion.poll(remaining, NANOSECONDS) ?: break
                completed++
                collected += runCatching { future.get() }.getOrElse { Result.failure(it) }
                if (returnAfterFirstResults && collected.lastOrNull()?.getOrNull()?.isNotEmpty() == true) break
                val foundCount = collected.asSequence().filter { it.isSuccess }.flatMap { it.getOrDefault(emptyList()).asSequence() }
                    .distinctBy { "${it.provider?.key ?: it.sourceUrl}|${it.id}" }.take(maxRows).count()
                if (foundCount >= maxRows) break
            }
            requests.forEach { it.cancel(true) }
            if (completed < requests.size) collected += Result.failure(IllegalStateException("${requests.size - completed} 个接口响应超时"))
            collected
        } finally {
            executor.shutdownNow()
        }
        val rows = outcomes.mapNotNull { it.getOrNull() }.flatten().distinctBy { "${it.provider?.key ?: it.sourceUrl}|${it.id}" }
        if (rows.isEmpty() && outcomes.isNotEmpty() && outcomes.all { it.isFailure }) {
            val reasons = outcomes.mapNotNull { it.exceptionOrNull()?.let(::describeFailure) }.distinct().take(4)
            throw IllegalStateException(reasons.joinToString("；").ifBlank { "影视接口暂时无法访问" })
        }
        return rows.take(maxRows)
    }

    fun searchProvider(provider: MovieApiProvider, query: String, context: Context? = null): List<MovieItem> {
        if (provider.api.startsWith("csp_")) {
            val host = context ?: error("TVBox Java spider requires Android context")
            val body = if (query.isBlank()) TvBoxJavaSpiderRuntime.recommendations(host, provider.scriptProvider())
            else TvBoxJavaSpiderRuntime.search(host, provider.scriptProvider(), query)
            return parseRows(body, provider)
        }
        if (provider.type == 3 && provider.api.substringBefore('?').endsWith(".js", true)) {
            val body = if (query.isBlank()) TvBoxJsRuntime.recommendations(provider.scriptProvider())
            else TvBoxJsRuntime.search(provider.scriptProvider(), query)
            return parseRows(body, provider)
        }
        val body = request(
            withQuery(provider.api, "videolist", if (query.isBlank()) emptyMap() else mapOf("wd" to query)),
            provider.headers
        )
        return parseRows(body, provider)
    }

    fun details(item: MovieItem, context: Context? = null): MovieItem {
        if (item.playUrls.any { it.isNotBlank() }) return item
        if (item.provider?.api?.startsWith("csp_") == true) {
            val host = context ?: error("TVBox Java spider requires Android context")
            val detailed = parseRows(TvBoxJavaSpiderRuntime.detail(host, item.provider.scriptProvider(), item.id), item.provider).firstOrNull()
            return detailed ?: item
        }
        if (item.provider?.type == 3 && item.provider.api.substringBefore('?').endsWith(".js", true)) {
            val detailed = parseRows(TvBoxJsRuntime.detail(item.provider.scriptProvider(), item.id), item.provider)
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
        if (item.provider?.api?.startsWith("csp_") == true) {
            val host = context ?: error("TVBox Java spider requires Android context")
            val response = TvBoxJavaSpiderRuntime.player(host, item.provider.scriptProvider(), line, url)
            val root = JSONObject(response)
            val headers = root.optJSONObject("header") ?: root.optJSONObject("headers")
            return MovieMedia(root.optString("url").ifBlank { url }, headers?.let { json -> json.keys().asSequence().associateWith(json::optString) }.orEmpty())
        }
        val provider = item.provider?.takeIf { it.type == 3 && it.api.substringBefore('?').endsWith(".js", true) }
            ?: return MovieMedia(url, item.provider?.headers.orEmpty())
        val response = TvBoxJsRuntime.player(provider.scriptProvider(), line, url)
        val root = JSONObject(response)
        val resolved = root.optString("url").ifBlank { url }
        val headers = root.optJSONObject("header") ?: root.optJSONObject("headers")
        val requestHeaders = headers?.let { json -> json.keys().asSequence().associateWith { json.optString(it) } }.orEmpty()
        return MovieMedia(resolved, requestHeaders)
    }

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

    private fun parseRows(body: String, provider: MovieApiProvider): List<MovieItem> {
        val trimmed = body.trimStart('\uFEFF').trim()
        val root = runCatching { JSONObject(trimmed) }.getOrNull()
        val rows = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            root == null -> JSONArray()
            root.optJSONArray("list") != null -> root.optJSONArray("list")!!
            root.optJSONObject("data")?.optJSONArray("list") != null -> root.optJSONObject("data")!!.optJSONArray("list")!!
            root.optJSONArray("data") != null -> root.optJSONArray("data")!!
            root.has("vod_id") || root.has("id") || root.has("url") -> JSONArray().put(root)
            root.optJSONObject("data")?.let { it.has("vod_id") || it.has("id") || it.has("url") } == true -> JSONArray().put(root.optJSONObject("data"))
            else -> JSONArray()
        }
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optString("vod_id", row.optString("id", row.optString("url")))
            val title = row.optString("vod_name", row.optString("name", row.optString("title")))
            if (id.isBlank() || title.isBlank()) return@mapNotNull null
            MovieItem(
                id, title, row.optString("vod_pic", row.optString("pic", row.optString("pic_url", row.optString("img")))), provider.name, provider.api,
                row.optString("vod_play_from").split("$$$"), row.optString("vod_play_url").split("$$$"), provider
            )
        }
    }

    private fun collectProviders(
        address: String,
        sourceName: String,
        visited: MutableSet<String>,
        depth: Int,
        parallelChildren: Boolean = true
    ): List<MovieApiProvider> {
        if (depth > 3 || !visited.add(address) || visited.size > 40) return emptyList()
        val root = JSONObject(normalizeConfig(request(address)))
        val sites = root.optJSONArray("sites") ?: root.optJSONObject("data")?.optJSONArray("sites")
        if (sites != null) {
            return (0 until sites.length()).mapNotNull { sites.optJSONObject(it) }.mapNotNull { site ->
                val type = site.optInt("type", 1)
                val api = site.optString("api")
                if (type !in setOf(1, 3) || api.isBlank()) return@mapNotNull null
                val resolvedApi = if (api.startsWith("csp_")) api else resolve(address, api)
                val name = site.optString("name").ifBlank { sourceName }
                val headers = site.optJSONObject("headers")?.let { json ->
                    json.keys().asSequence().associateWith { json.optString(it) }
                }.orEmpty()
                MovieApiProvider(
                    key = site.optString("key").ifBlank { "${address.hashCode()}-${site.optString("name").hashCode()}" },
                    name = name,
                    api = resolvedApi,
                    configUrl = address,
                    type = type,
                    extension = site.opt("ext")?.takeIf { type == 3 }?.let { ext ->
                        when (ext) {
                            is JSONObject, is JSONArray -> ext.toString()
                            else -> ext.toString().let { value ->
                                if (value.startsWith("./") || value.startsWith("../")) resolve(address, value) else value
                            }
                        }
                    }.orEmpty(),
                    spider = root.optString("spider").takeIf(String::isNotBlank)?.let { spec ->
                        val parts = spec.split(';')
                        val spiderUrl = if (parts.first().startsWith("http://", true) || parts.first().startsWith("https://", true)) parts.first() else resolve(address, parts.first())
                        spiderUrl + if (parts.size > 1) ";" + parts.drop(1).joinToString(";") else ""
                    }.orEmpty(),
                    headers = headers,
                    searchable = type != 3 || !site.has("searchable") || site.optInt("searchable", 0) == 1
                ).takeIf { type != 3 || api.startsWith("csp_") || api.substringBefore('?').endsWith(".js", true) }
            }.distinctBy { it.key }
        }
        val urls = root.optJSONArray("urls") ?: root.optJSONObject("data")?.optJSONArray("urls")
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
            val selectedChildren = children.take(16)
            val groups = if (parallelChildren && selectedChildren.size > 1) {
                val childExecutor = Executors.newFixedThreadPool(minOf(8, selectedChildren.size))
                try {
                    val calls = selectedChildren.map { child ->
                        Callable {
                            runCatching {
                                collectProviders(child, sourceName, LinkedHashSet(visited), depth + 1, parallelChildren = false)
                            }.getOrDefault(emptyList())
                        }
                    }
                    childExecutor.invokeAll(calls, 35, TimeUnit.SECONDS).mapNotNull { future ->
                        runCatching { future.get() }.getOrNull()?.takeIf { it.isNotEmpty() }
                    }
                } finally {
                    childExecutor.shutdownNow()
                }
            } else {
                selectedChildren.map { child ->
                    runCatching { collectProviders(child, sourceName, visited, depth + 1, parallelChildren = false) }.getOrDefault(emptyList())
                }.filter { it.isNotEmpty() }
            }
            val perChild = 8
            return (0 until perChild).flatMap { index -> groups.mapNotNull { it.getOrNull(index) } }.distinct()
        }
        return listOf(MovieApiProvider(sourceName, sourceName, address, address, type = 1))
    }

    private fun resolve(base: String, value: String): String = when {
        value.startsWith("http://", true) || value.startsWith("https://", true) -> value
        else -> URL(URL(base), value).toExternalForm()
    }

    private fun request(address: String, headers: Map<String, String> = emptyMap()): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("User-Agent", "OmniPlayer/1.0")
        headers.forEach(connection::setRequestProperty)
        return try {
            require(connection.responseCode in 200..299) { "接口返回 HTTP ${connection.responseCode}" }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val result = StringBuilder()
                val buffer = CharArray(8192)
                var remaining = 8 * 1024 * 1024
                while (remaining > 0) {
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

    private class ProviderFailure(name: String, reason: String, cause: Throwable) : IllegalStateException("$name：$reason", cause)

    private const val PROVIDER_CACHE_TTL_MS = 15 * 60 * 1000L
    private const val FETCH_TIMEOUT_MS = 75_000L
    private const val RECOMMENDATION_TIMEOUT_MS = 25_000L
    private const val FETCH_CONCURRENCY = 16
    private const val CHECK_TIMEOUT_MS = 6_000L
    private const val CHECK_KEYWORD = "\u8718\u86db\u4fa0"
}
