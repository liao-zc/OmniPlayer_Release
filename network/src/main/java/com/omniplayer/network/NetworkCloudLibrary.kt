package com.omniplayer.network

import com.omniplayer.network.model.*

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

/** Native port of the userscript "无损云解析" chain: suggest -> detail -> episode match. */
object NetworkCloudLibrary {
    const val SITE = "https://wsyzy.cc"
    const val API = "https://api.wsyzy.net/api.php/provide/vod/"
    const val PLAYER = "https://wsyzy.vip/m3u8/?url="
    private const val REFERER = "https://wsyzy.vip/"
    private const val AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    private const val MEDIA_EXTENSIONS = ".mp4,.m3u8,.mpd,.webm,.mkv,.ts,.flv"

    private val SITE_NAMES = listOf(
        "爱奇艺", "腾讯视频", "腾讯", "优酷", "芒果TV", "芒果", "哔哩哔哩", "bilibili", "B站",
        "搜狐视频", "搜狐", "乐视视频", "乐视", "PPTV聚力", "PPTV", "1905电影网", "1905",
        "土豆网", "土豆", "风行网", "风行", "西瓜视频", "咪咕视频", "咪咕", "AcFun"
    )
    private val SITE_PATTERN = SITE_NAMES.joinToString("|")

    suspend fun findEpisode(
        title: String,
        targetEpisode: Int,
        onChoice: (suspend (List<CloudChoice>) -> CloudChoice?)? = null
    ): CloudEpisode? = withContext(Dispatchers.IO) {
        val primary = cleanTitle(title).ifBlank { title.trim() }
        if (primary.length < 2) return@withContext null
        var query = primary
        var candidates = runCatching { search(query) }.getOrDefault(emptyList())
        if (candidates.isEmpty()) {
            delay(600)
            candidates = runCatching { search(query) }.getOrDefault(emptyList())
        }
        if (candidates.isEmpty()) {
            val alternative = cleanTitle(title)
            if (alternative.length >= 2 && alternative != query) {
                query = alternative
                candidates = runCatching { search(query) }.getOrDefault(emptyList())
            }
        }
        if (candidates.isEmpty()) return@withContext null

        val ranked = rankCandidates(candidates, query)
        var hit: CloudWork? = null
        val details: Map<String, CloudRecord> = if (ranked.size == 1) emptyMap()
        else runCatching { fetchDetails(ranked.map { it.id }) }.getOrDefault(emptyMap())

        if (ranked.size == 1) {
            hit = ranked.first()
        } else {
            if (targetEpisode > 0) {
                val viable = ranked.filter { (details[it.id]?.episodes?.size ?: 0) >= targetEpisode }
                if (viable.size == 1) hit = viable.first()
            }
            if (hit == null && ranked.first().score == 4 && (ranked.size < 2 || ranked[1].score < 3)) {
                hit = ranked.first()
            }
            if (hit == null) {
                val choices = ranked
                    .sortedWith(
                        compareByDescending<CloudWork> { details[it.id]?.year?.toIntOrNull() ?: 0 }
                            .thenByDescending { it.score }
                    )
                    .map { CloudChoice(it.id, it.name, subtitleOf(details[it.id])) }
                val chosen = onChoice?.invoke(choices)
                hit = chosen?.let { picked -> ranked.firstOrNull { it.id == picked.id } } ?: ranked.first()
            }
        }
        val work = hit ?: return@withContext null
        val record = details[work.id]
            ?: runCatching { fetchDetails(listOf(work.id)) }.getOrDefault(emptyMap())[work.id]
            ?: return@withContext null
        if (record.episodes.isEmpty()) return@withContext null
        val index = if (targetEpisode > 0) record.episodes.indexOfFirst { firstNumber(it.name) == targetEpisode } else -1
        record.episodes[if (index >= 0) index else 0]
    }
    /** Playback headers expected by the official wsyzy player/CDN. */
    fun mediaHeaders(): Map<String, String> = mapOf(
        "User-Agent" to AGENT,
        "Referer" to REFERER,
        "Origin" to "https://wsyzy.vip"
    )

    fun playerPage(url: String): String = PLAYER + URLEncoder.encode(url, "UTF-8")

    fun isDirectMedia(value: String): Boolean {
        val clean = value.substringBefore('?').lowercase()
        return (value.startsWith("http://", true) || value.startsWith("https://", true)) &&
            MEDIA_EXTENSIONS.split(',').any(clean::endsWith)
    }

    /** Episode number resolution copied from the userscript. */
    internal fun currentEpisodeNumber(pageUrl: String, episodeTitle: String): Int {
        Regex("[?&](?:episode|p|e|cur)=(\\d{1,5})(?!\\d)", RegexOption.IGNORE_CASE)
            .find(pageUrl)?.let { return it.groupValues[1].toIntOrNull() ?: 0 }
        Regex("/p(\\d{1,5})\\.html", RegexOption.IGNORE_CASE)
            .find(pageUrl)?.let { return it.groupValues[1].toIntOrNull() ?: 0 }
        Regex("\\u7b2c\\s*(\\d{1,8})\\s*[\\u96c6\\u671f\\u8bdd\\u56de]|(?:episode|ep)\\s*(\\d{1,8})", RegexOption.IGNORE_CASE)
            .find(episodeTitle)?.let { match ->
                return match.groupValues.drop(1).firstOrNull(String::isNotBlank)?.toIntOrNull() ?: 0
            }
        Regex("\\d{1,8}").find(episodeTitle)?.let { return it.value.toIntOrNull() ?: 0 }
        return 0
    }

    /** Strips platform names and marketing text, keeping the actual drama title. */
    internal fun cleanTitle(raw: String?): String {
        var text = raw.orEmpty().replace(Regex("[《》【】「」]"), "")
        text = text.replace(
            Regex("(?:^|[\\s\\-_：:|｜，,。·]+)(?:$SITE_PATTERN)(?=$|[\\s\\-_：:|｜，,。·]+)", RegexOption.IGNORE_CASE),
            " "
        )
        text = text.replace(Regex("^(?:$SITE_PATTERN)+", RegexOption.IGNORE_CASE), "")
        text = text.replace(Regex("(?:[\\s\\-_：:|｜]+|^)(?:$SITE_PATTERN)$", RegexOption.IGNORE_CASE), "")
        text = text.replace(Regex("在线观看|高清正版|免费观看|完整版|正片|预告|全集"), "")
        val siteWords = SITE_NAMES.toSet()
        val parts = text.split(Regex("[-_\\s（(|｜]"))
            .map { it.replace(Regex("第.+[集季部]"), "").trim() }
            .filter { it.isNotEmpty() }
        return parts.firstOrNull {
            it.length >= 2 && it !in siteWords && !Regex("第\\d{1,8}[集期话季]").containsMatchIn(it)
        } ?: parts.firstOrNull().orEmpty()
    }

    /** exact > prefix > contains > reverse contains; single-char titles skip reverse contains. */
    internal fun rankCandidates(list: List<CloudWork>, title: String): List<CloudWork> {
        fun score(name: String): Int = when {
            name == title -> 4
            name.startsWith(title) -> 3
            name.contains(title) -> 2
            title.length >= 2 && title.contains(name) -> 1
            else -> 0
        }
        return list.map { it.copy(score = score(it.name)) }.sortedByDescending { it.score }
    }

    internal fun parseEpisodes(playUrl: String): List<CloudEpisode> {
        if (playUrl.isBlank()) return emptyList()
        return playUrl.substringBefore("$$$").split('#').mapNotNull { part ->
            val split = part.indexOf('$')
            val name = if (split > 0) part.substring(0, split) else ""
            val url = if (split > 0) part.substring(split + 1) else part
            if (url.startsWith("http://", true) || url.startsWith("https://", true)) CloudEpisode(name, url) else null
        }
    }
    private fun search(title: String): List<CloudWork> {
        val body = get("$SITE/index.php/ajax/suggest?mid=1&wd=" + URLEncoder.encode(title, "UTF-8"))
        val list = JSONObject(body).optJSONArray("list") ?: return emptyList()
        return (0 until list.length()).mapNotNull { index ->
            val row = list.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("id")
            val name = row.optString("name")
            if (id.isBlank() || name.isBlank()) null else CloudWork(id, name)
        }
    }

    private fun fetchDetails(ids: List<String>): Map<String, CloudRecord> {
        if (ids.isEmpty()) return emptyMap()
        val body = get("$API?ac=detail&ids=" + ids.joinToString(","))
        val list = JSONObject(body).optJSONArray("list") ?: return emptyMap()
        val result = linkedMapOf<String, CloudRecord>()
        for (index in 0 until list.length()) {
            val row = list.optJSONObject(index) ?: continue
            val id = row.optString("vod_id")
            if (id.isBlank()) continue
            result[id] = CloudRecord(
                id,
                row.optString("vod_year"),
                row.optString("type_name"),
                row.optString("vod_remarks"),
                parseEpisodes(row.optString("vod_play_url"))
            )
        }
        return result
    }

    private fun subtitleOf(record: CloudRecord?): String = listOfNotNull(
        record?.typeName?.takeIf { it.isNotBlank() },
        record?.year?.takeIf { it.isNotBlank() },
        record?.remarks?.takeIf { it.isNotBlank() },
        record?.episodes?.size?.takeIf { it > 0 }?.let { "共${it}集" }
    ).joinToString(" · ")

    private fun firstNumber(value: String): Int? =
        Regex("\\d{1,8}").find(value)?.value?.toIntOrNull()

    private fun get(url: String): String = Jsoup.connect(url)
        .userAgent(AGENT)
        .header("Referer", "$SITE/")
        .ignoreContentType(true)
        .timeout(8_000)
        .execute()
        .body()
}
