package com.omniplayer.movie

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class MovieItem(val id: String, val title: String, val poster: String, val sourceName: String, val sourceUrl: String, val playFrom: List<String> = emptyList(), val playUrls: List<String> = emptyList())

object MovieCatalog {
    fun fetch(source: MovieSource, query: String = ""): List<MovieItem> {
        val endpoints = collectApiEndpoints(source.url, linkedSetOf(), 0).take(16)
        require(endpoints.isNotEmpty()) { "此源依赖 TVBox 脚本，当前版本只支持标准 JSON CMS API" }
        val executor = Executors.newFixedThreadPool(minOf(endpoints.size, 4))
        val outcomes: List<Result<List<MovieItem>>> = try {
            val requests = endpoints.map { endpoint ->
                Callable<Result<List<MovieItem>>> {
                    runCatching {
                        parseRows(
                            request(withQuery(endpoint, "videolist", if (query.isBlank()) emptyMap() else mapOf("wd" to query))),
                            source.name,
                            endpoint
                        )
                    }
                }
            }
            executor.invokeAll(requests, 40, TimeUnit.SECONDS).map { future ->
                try {
                    future.get()
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
        } finally {
            executor.shutdownNow()
        }
        val rows = outcomes.mapNotNull { it.getOrNull() }.flatten().distinctBy { "${it.sourceUrl}|${it.id}" }
        if (rows.isEmpty() && outcomes.isNotEmpty() && outcomes.all { it.isFailure }) {
            val reasons = outcomes.mapNotNull { it.exceptionOrNull()?.localizedMessage }.distinct().take(2)
            throw IllegalStateException(reasons.joinToString("；").ifBlank { "影视接口暂时无法访问" })
        }
        return rows
    }

    fun details(item: MovieItem): MovieItem {
        if (item.playUrls.any { it.isNotBlank() }) return item
        val address = withQuery(item.sourceUrl, "detail", mapOf("ids" to item.id))
        val detailed = parseRows(request(address), item.sourceName, item.sourceUrl).firstOrNull()
        return detailed ?: item
    }

    fun episodes(item: MovieItem): List<Pair<String, String>> = item.playFrom.zip(item.playUrls).flatMap { (line, from) ->
        from.split("#").mapNotNull { part ->
            val split = part.split("$", limit = 2)
            if (split.size == 2 && split[1].isNotBlank()) split[0].ifBlank { "正片" } to split[1] else null
        }.map { (name, url) -> line to "$name|$url" }
    }

    internal fun parseRows(body: String, name: String, endpoint: String): List<MovieItem> {
        val root = JSONObject(body)
        val rows = root.optJSONArray("list") ?: root.optJSONObject("data")?.optJSONArray("list") ?: JSONArray()
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optString("vod_id", row.optString("id"))
            val title = row.optString("vod_name", row.optString("name"))
            if (id.isBlank() || title.isBlank()) return@mapNotNull null
            MovieItem(id, title, row.optString("vod_pic", row.optString("pic")), name, endpoint,
                row.optString("vod_play_from").split("$$$"), row.optString("vod_play_url").split("$$$"))
        }
    }

    private fun collectApiEndpoints(address: String, visited: MutableSet<String>, depth: Int): List<String> {
        if (depth > 3 || !visited.add(address) || visited.size > 40) return emptyList()
        val root = JSONObject(normalizeConfig(request(address)))
        val sites = root.optJSONArray("sites") ?: root.optJSONObject("data")?.optJSONArray("sites")
        if (sites != null) {
            return (0 until sites.length()).mapNotNull { sites.optJSONObject(it) }
                .filter { it.optInt("type", 1) == 1 }
                .map { it.optString("api") }
                .filter { it.startsWith("http://") || it.startsWith("https://") }
                .distinct()
        }
        val urls = root.optJSONArray("urls") ?: root.optJSONObject("data")?.optJSONArray("urls")
        if (urls != null) {
            return (0 until urls.length()).mapNotNull { urls.optJSONObject(it)?.optString("url") }
                .filter { it.startsWith("http://") || it.startsWith("https://") }
                .flatMap { child -> runCatching { collectApiEndpoints(child, visited, depth + 1) }.getOrDefault(emptyList()) }
                .distinct()
        }
        return listOf(address)
    }

    private fun request(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("User-Agent", "OmniPlayer/1.0")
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
}
