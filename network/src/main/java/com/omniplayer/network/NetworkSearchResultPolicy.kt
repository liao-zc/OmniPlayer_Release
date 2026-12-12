package com.omniplayer.network

import com.omniplayer.network.model.NetworkVideo
import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class NetworkResultSort(val label: String) {
    Relevance("匹配度"),
    Newest("时间"),
    Name("名称"),
    Size("大小")
}

internal object NetworkSearchResultPolicy {
    private val supplementaryTitle = Regex(
        "花絮|精彩片段|片段|幕后|采访|訪談|预告|預告|先导片|先導片|宣传片|宣傳片|精彩看点|精彩看點|抢先看|搶先看|纯享|純享|未播|加更|彩蛋|独家|獨家|专访|專訪|名场面|名場面|加料|番外|正片回顾|正片回顧|直拍|音乐剧|全球行|巅峰会|巔峰會|大合集|歌曲合集|节目合集|盘点|盤點|十大.{0,8}(?:现场|現場|盲选|盲選)|直播回放|游戏实况|遊戲實況|20\\d{6}[-_ ]\\d{6}|reaction|highlights?|behind[_\\s-]*the[_\\s-]*scenes|making[-_ ]?of|trailers?|teasers?|previews?|short[_\\s-]*videos?|\\bclips?\\b|bonus[_\\s-]*features?",
        RegexOption.IGNORE_CASE
    )
    private val publishKeys = setOf(
        "pubdate", "publishtime", "releasetime", "createtime", "updatetime", "lastupdate",
        "modifytime", "posttime", "showdate", "ctime", "timestamp", "date"
    )
    private val byteSizeKeys = setOf(
        "filesize", "filesizebytes", "sizebytes", "videosizebytes", "totalbytes", "bytes"
    )
    private val metadataTypeKeys = setOf(
        "contenttype", "videotype", "cardtype", "resulttype", "mediatype", "itemtype", "biztype",
        "typename", "tname", "category", "categoryname"
    )
    private val supplementaryType = Regex(
        "花絮|片段|幕后|预告|預告|直播|游戏|遊戲|音乐剧|音樂劇|音乐现场|音樂現場|reaction|highlight|trailer|preview|clip",
        RegexOption.IGNORE_CASE
    )
    private val supplementaryFlagKeys = setOf("isclip", "istrailer", "ishighlight", "isbonus", "ispreview")
    /**
     * 综艺搜索里常见“正片衍生”卡片：踢馆赛、直播间、音乐小屋、宝藏版、特别篇等。
     * 这些内容仍然保留在结果中，但排序必须排在正片季卡之后。
     */
    private val spinOffTitle = Regex(
        "直播间|直播間|踢馆|踢館|音乐小屋|音樂小屋|宝藏版|寶藏版|校园推介会|校園推介會|动画版|動畫版|特别篇|特別篇|特别版|特別版|特别季|特別季|精编版|精編版|彩排|探班|发布会|發布會|见面会|見面會|后台|後台|路透|练习室|練習室|衍生|周边|周邊|音乐节|音樂節|演唱会|演唱會|盛典|颁奖|頒獎",
        RegexOption.IGNORE_CASE
    )
    /** 正片标题在搜索词之后只允许剩余“季/期/集/年份”等季数标记。 */
    private val seasonMarker = Regex(
        "^(?:第[0-9一二三四五六七八九十百零〇]{1,4}(?:季|期|集|部|回|届|屆|年)|(?:19|20)[0-9]{2}|[0-9]{1,2}季?|season[0-9]{1,2}|s[0-9]{1,2}|[一二三四五六七八九十]{1,3}季?)*$",
        RegexOption.IGNORE_CASE
    )
    /** Year prefix allowed before the requested title. */
    private val leadingYear = Regex("^(?:19|20)[0-9]{2}$")
    private val dateFormats = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSX", "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd", "yyyyMMdd"
    )

    /** Search cards shorter than this are individual clips rather than a full episode/show. */
    private const val shortClipMaximumSeconds = 20 * 60L

    fun isShortClip(video: NetworkVideo): Boolean =
        video.episodeCount <= 1 && video.episodes.size <= 1 &&
            video.durationSeconds in 1..shortClipMaximumSeconds

    /** Reads a provider duration that is either a second count or a `mm:ss` / `hh:mm:ss` string. */
    fun parseDurationSeconds(value: Any?): Long {
        if (value is Number) return value.toLong().takeIf { it > 0L } ?: 0L
        val text = value?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return 0L
        text.toLongOrNull()?.let { seconds -> if (seconds > 0L) return seconds }
        val parts = text.split(':')
        if (parts.size !in 2..3) return 0L
        val numbers = parts.map { it.trim().toLongOrNull() ?: return 0L }
        return when (numbers.size) {
            2 -> numbers[0] * 60 + numbers[1]
            else -> numbers[0] * 3600 + numbers[1] * 60 + numbers[2]
        }
    }

    fun isSupplementary(title: String): Boolean = supplementaryTitle.containsMatchIn(title)

    /** 综艺衍生卡片：踢馆赛、直播间、音乐小屋、音乐节、特别篇等。 */
    fun isSpinOff(title: String): Boolean = spinOffTitle.containsMatchIn(title) || isSupplementary(title)

    /**
     * 搜索到正片季卡时，把同系列的独立花絮/衍生/短片段卡片从结果页隐藏，
     * 避免“卡片基本都是花絮”的情况；匹配不到正片时保留全部结果。
     */
    fun preferMainSeries(videos: List<NetworkVideo>, query: String): List<NetworkVideo> {
        val wanted = normalize(query)
        if (wanted.isBlank()) return videos
        val hasMainSeries = videos.any { video ->
            val title = normalize(video.title)
            title == wanted || isMainSeriesTitle(wanted, title)
        }
        if (!hasMainSeries) return videos
        return videos.filterNot { video ->
            val title = normalize(video.title)
            title != wanted && !isMainSeriesTitle(wanted, title) &&
                (video.isSupplementary || isShortClip(video) || isSpinOff(video.title))
        }
    }

    fun isSupplementaryResult(value: JSONObject, title: String): Boolean {
        if (isSupplementary(title)) return true
        return hasTrueFlag(value) || findString(value) { key, text ->
            key in metadataTypeKeys && supplementaryType.containsMatchIn(text)
        }
    }

    fun metadata(value: JSONObject): SearchMetadata = SearchMetadata(
        publishedAtMs = findLong(value, publishKeys)?.let(::normalizeTimestamp) ?: 0L,
        sizeBytes = findLong(value, byteSizeKeys)?.takeIf { it > 0L } ?: 0L
    )

    fun parsePublishedAt(value: String): Long = parseLong(value)?.let(::normalizeTimestamp) ?: 0L

    fun parseSizeBytes(value: String): Long = parseLong(value)?.takeIf { it > 0L } ?: 0L

    fun sort(videos: List<NetworkVideo>, query: String, mode: NetworkResultSort): List<NetworkVideo> =
        videos.withIndex().sortedWith { left, right ->
            val compared = when (mode) {
                NetworkResultSort.Relevance -> relevance(query, right.value).compareTo(relevance(query, left.value))
                NetworkResultSort.Newest -> compareKnownDescending(left.value.publishedAtMs, right.value.publishedAtMs)
                NetworkResultSort.Name -> Collator.getInstance(Locale.CHINA).compare(left.value.title, right.value.title)
                NetworkResultSort.Size -> compareKnownDescending(left.value.sizeBytes, right.value.sizeBytes)
            }
            if (compared != 0) compared else left.index.compareTo(right.index)
        }.map { it.value }

    fun hasPublishedAt(videos: List<NetworkVideo>): Boolean = videos.any { it.publishedAtMs > 0L }

    fun hasSize(videos: List<NetworkVideo>): Boolean = videos.any { it.sizeBytes > 0L }

    private fun relevance(query: String, video: NetworkVideo): Int {
        val wanted = normalize(query)
        val title = normalize(video.title)
        if (wanted.isBlank() || title.isBlank()) return 0
        val supplementary = isSupplementary(video.title)
        val spinOff = spinOffTitle.containsMatchIn(video.title)
        val base = when {
            title == wanted -> 10_000
            isMainSeriesTitle(wanted, title) -> 9_000
            title.startsWith(wanted) -> 7_000
            title.contains(wanted) -> 5_000
            wanted.split(' ').filter(String::isNotBlank).all(title::contains) -> 3_000
            normalize(video.description).contains(wanted) -> 1_000
            else -> 0
        }
        if (base == 0) return 0
        // 正片季卡永远排在花絮/衍生卡片之前，避免“花絮卡片挤掉正片”的搜索结果。
        val capped = when {
            supplementary -> base.coerceAtMost(500)
            spinOff -> base.coerceAtMost(800)
            isShortClip(video) -> base.coerceAtMost(1_200)
            else -> base
        }
        val seasonBoost = when {
            supplementary -> 0
            video.isOfficialCollection -> 600
            video.episodeCount > 1 -> 400
            else -> 0
        }
        return capped + seasonBoost + (wanted.length.coerceAtMost(title.length) / 10)
    }

    /** A title is a main series card when only season, episode, or year markers follow the query. */
    internal fun isMainSeriesTitle(query: String, title: String): Boolean {
        val wanted = normalize(query)
        val normalized = normalize(title)
        if (wanted.isBlank() || normalized.length <= wanted.length) return false
        if (normalized.startsWith(wanted)) {
            return seasonMarker.matches(normalized.substring(wanted.length))
        }
        // A leading year is also a valid main series marker.
        if (normalized.endsWith(wanted)) {
            return leadingYear.matches(normalized.dropLast(wanted.length))
        }
        return false
    }

    private fun normalize(value: String): String =
        java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
            .lowercase().filter(Char::isLetterOrDigit)

    private fun compareKnownDescending(first: Long, second: Long): Int = when {
        first <= 0L && second <= 0L -> 0
        first <= 0L -> 1
        second <= 0L -> -1
        else -> second.compareTo(first)
    }

    private fun normalizeTimestamp(value: Long): Long = when {
        value in 1_000_000_000L..9_999_999_999L -> value * 1_000L
        value >= 10_000_000_000L -> value
        value in 19_000_101L..20_991_231L -> parseDate(value.toString()) ?: 0L
        else -> 0L
    }

    private fun findLong(root: JSONObject, acceptedKeys: Set<String>): Long? {
        fun visit(value: Any?, depth: Int): Long? {
            if (depth > 12) return null
            when (value) {
                is JSONObject -> {
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val rawKey = keys.next()
                        val key = normalizeKey(rawKey)
                        val child = value.opt(rawKey)
                        if (key in acceptedKeys) parseLong(child)?.let { return it }
                        visit(child, depth + 1)?.let { return it }
                    }
                }
                is JSONArray -> for (index in 0 until value.length()) visit(value.opt(index), depth + 1)?.let { return it }
            }
            return null
        }
        return visit(root, 0)
    }

    private fun findString(root: JSONObject, matches: (String, String) -> Boolean): Boolean {
        fun visit(value: Any?, depth: Int): Boolean {
            if (depth > 12) return false
            when (value) {
                is JSONObject -> {
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val rawKey = keys.next()
                        val child = value.opt(rawKey)
                        if (child is String && matches(normalizeKey(rawKey), child)) return true
                        if (visit(child, depth + 1)) return true
                    }
                }
                is JSONArray -> for (index in 0 until value.length()) if (visit(value.opt(index), depth + 1)) return true
            }
            return false
        }
        return visit(root, 0)
    }

    private fun hasTrueFlag(root: JSONObject): Boolean {
        fun visit(value: Any?, depth: Int): Boolean {
            if (depth > 12) return false
            when (value) {
                is JSONObject -> {
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val rawKey = keys.next()
                        val key = normalizeKey(rawKey)
                        val child = value.opt(rawKey)
                        val enabled = child == true || child == 1 || child == 1L ||
                            child is String && child.equals("true", ignoreCase = true)
                        if (key in supplementaryFlagKeys && enabled) return true
                        if (visit(child, depth + 1)) return true
                    }
                }
                is JSONArray -> for (index in 0 until value.length()) if (visit(value.opt(index), depth + 1)) return true
            }
            return false
        }
        return visit(root, 0)
    }

    private fun parseLong(value: Any?): Long? {
        if (value is Number) return value.toLong()
        val text = value?.toString()?.trim().orEmpty()
        text.toLongOrNull()?.let { return it }
        val unitSize = Regex("(?i)^([0-9]+(?:\\.[0-9]+)?)\\s*(B|K|KB|M|MB|G|GB)$").matchEntire(text)
        if (unitSize != null) {
            val factor = when (unitSize.groupValues[2].uppercase(Locale.ROOT)) {
                "G", "GB" -> 1024.0 * 1024 * 1024
                "M", "MB" -> 1024.0 * 1024
                "K", "KB" -> 1024.0
                else -> 1.0
            }
            return (unitSize.groupValues[1].toDoubleOrNull()?.times(factor))?.toLong()
        }
        return parseDate(text)
    }

    private fun parseDate(text: String): Long? {
        for (format in dateFormats) {
            val parsed = runCatching {
                SimpleDateFormat(format, Locale.US).apply { isLenient = false }.parse(text)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun normalizeKey(value: String): String = value.filter(Char::isLetterOrDigit).lowercase(Locale.ROOT)
}

internal data class SearchMetadata(val publishedAtMs: Long, val sizeBytes: Long)
