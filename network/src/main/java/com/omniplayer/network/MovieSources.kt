package com.omniplayer.network

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** User managed TVBox/CMS source endpoints. Only standard JSON CMS APIs are queried; spider scripts are never executed. */
data class MovieSource(val id: String, val name: String, val url: String, val enabled: Boolean = true)

object MovieSources {
    val defaults = listOf(
        MovieSource("dxawi", "dxawi", "https://dxawi.github.io/0/0.json"),
        MovieSource("ft", "饭太硬", "http://www.饭太硬.net/tv"),
        MovieSource("feimao", "肥猫", "http://肥猫.net"),
        MovieSource("maoyu", "摸鱼儿", "http://我不是.摸鱼儿.top"),
        MovieSource("wangexiao", "王二小放牛娃", "http://tvbox.王二小放牛娃.top"),
        MovieSource("wangexiao-new", "王二小放牛娃新接口", "https://9280.kstore.vip/newwex.json"),
        MovieSource("hjm", "哈基米", "https://17264.kstore.space/哈基米.png"),
        MovieSource("dm", "动漫城", "https://www.yingm.cc/dm/dm.json"),
        MovieSource("jundie", "俊佬", "http://home.jundie.top:81/top98.json"),
        MovieSource("daozhang", "道长", "https://cdn.gitmirror.com/bb/xduo/libs/master/index.json"),
        MovieSource("nanfeng", "南风", "https://raw.githubusercontent.com/yoursmile66/TVBox/main/XC.json"),
        MovieSource("cainisi", "菜妮丝", "https://tv.菜妮丝.top"),
        MovieSource("hgyx", "HG", "https://api.hgyx.vip/hgyx.json"),
        MovieSource("xhz", "小盒子", "http://xhztv.top/xhz"),
        MovieSource("xhz-4k", "小盒子4K", "http://xhztv.top/4k.json"),
        MovieSource("xyq", "香雅情", "https://raw.githubusercontent.com/xyq254245/xyqonlinerule/main/XYQTVBox.json"),
        MovieSource("baohui", "宝盒VIP", "https://raw.githubusercontent.com/guot55/YGBH/main/vip2.json"),
        MovieSource("zhenxin", "真心", "https://www.252035.xyz/z/FongMi.json"),
        MovieSource("gaotian", "高天流云", "https://raw.githubusercontent.com/gaotianliuyun/gao/master/js.json"),
        MovieSource("fenxiang", "分享", "https://raw.githubusercontent.com/maoystv/6/main/000.json"),
        MovieSource("duanju", "短剧", "http://box.ufuzi.com/tv/qq/短剧频道/api.json"),
        MovieSource("dongli", "东篱线路", "https://raw.githubusercontent.com/chitue/dongliTV/main/api.json"),
        MovieSource("aowu", "嗷呜线路", "https://9763.kstore.vip/aowu.json"),
        MovieSource("l-lao", "L佬线路", "https://android.lushunming.qzz.io/json/index.json"),
        MovieSource("apple-cms", "苹果CMS资源站", "https://pastebin.com/raw/gtbKvnE1"),
        MovieSource("xkyk", "星光影库", "https://xkykmovie.com/api/tvbox/config"),
        MovieSource("yh", "游魂多仓", "https://www.iyouhun.com/tv/dc", true),
        MovieSource("yh-backup", "游魂多仓（备）", "https://www.iyouhun.com/tv/yh", true),
        MovieSource("xiaosa", "潇洒接口", "https://9877.kstore.space/AnotherDS/api.json", true),
        MovieSource("xhztv-dc", "小盒子多仓", "http://xhztv.top/dc/", true),
        MovieSource("xhztv-backup", "小盒子多仓（备）", "http://xhztv.top/DC.txt", true),
        MovieSource("shiguang", "拾光多仓", "http://xmbjm.fh4u.org/dc.txt", true)
    )

    fun load(context: Context): List<MovieSource> {
        val raw = context.getSharedPreferences(PREFS, 0).getString(KEY, null) ?: return defaults
        return runCatching {
            val rows = JSONArray(raw)
            (0 until rows.length()).map { i -> rows.getJSONObject(i).let { MovieSource(it.getString("id"), it.getString("name"), it.getString("url"), it.optBoolean("enabled", true)) } }
                .filter { it.id.isNotBlank() && it.name.isNotBlank() && isHttp(it.url) }
        }.getOrDefault(defaults)
    }

    fun save(context: Context, sources: List<MovieSource>) {
        require(sources.map { it.id }.distinct().size == sources.size) { "接口源 ID 重复" }
        val rows = JSONArray()
        sources.forEach { source ->
            require(source.name.isNotBlank() && isHttp(source.url)) { "接口源名称或 HTTP 地址无效" }
            rows.put(JSONObject().put("id", source.id).put("name", source.name).put("url", source.url).put("enabled", source.enabled))
        }
        context.getSharedPreferences(PREFS, 0).edit().putString(KEY, rows.toString()).apply()
    }

    private fun isHttp(url: String) = url.startsWith("http://", true) || url.startsWith("https://", true)
    private const val PREFS = "movie-player-settings"
    private const val KEY = "sources"
}

data class MovieItem(val id: String, val title: String, val poster: String, val sourceName: String, val sourceUrl: String, val playFrom: List<String> = emptyList(), val playUrls: List<String> = emptyList())

object MovieCatalog {
    fun fetch(source: MovieSource, query: String = ""): List<MovieItem> {
        val endpoints = collectApiEndpoints(source.url, linkedSetOf(), 0).take(16)
        require(endpoints.isNotEmpty()) { "此源依赖 TVBox 脚本，当前版本只支持标准 JSON CMS API" }
        val executor = Executors.newFixedThreadPool(minOf(endpoints.size, 4))
        val rows = try {
            executor.invokeAll(endpoints.map { endpoint -> Callable {
                runCatching {
                    parseRows(request(withQuery(endpoint, "videolist", if (query.isBlank()) emptyMap() else mapOf("wd" to query))), source.name, endpoint)
                }.getOrDefault(emptyList())
            } }, 40, TimeUnit.SECONDS).flatMap { future ->
                runCatching { future.get() }.getOrDefault(emptyList())
            }
        } finally {
            executor.shutdownNow()
        }
        return rows.distinctBy { "${it.sourceUrl}|${it.id}" }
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

    private fun normalizeConfig(body: String): String = body.trimStart('\uFEFF').lineSequence()
        .filterNot { it.trimStart().startsWith("//") }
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

object MovieLibrary {
    fun playlist(context: Context) = NetworkLibrary.playlist(context)
    fun favorites(context: Context) = NetworkLibrary.favorites(context)
    fun history(context: Context) = NetworkLibrary.history(context)
    fun addToPlaylist(context: Context, row: com.omniplayer.network.model.NetworkRecord) = NetworkLibrary.addToPlaylist(context, row)
    fun addFavorite(context: Context, row: com.omniplayer.network.model.NetworkRecord) = NetworkLibrary.addFavorite(context, row)
    fun addHistory(context: Context, row: com.omniplayer.network.model.NetworkRecord) = NetworkLibrary.recordHistory(context, row)
}
