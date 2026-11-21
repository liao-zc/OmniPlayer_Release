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
    const val ENTRY = "https://go.88lin.eu.org/vip/"
    const val SITE = "https://wsyzy.cc"
    const val API = "$SITE/api.php/provide/vod/"
    const val PLAYER = "https://wsyzy.vip/m3u8/?url="
    private const val REFERER = "https://wsyzy.vip/"
    private const val AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    private const val MEDIA_EXTENSIONS = ".mp4,.m3u8,.mpd,.webm,.mkv,.ts,.flv"
    private const val API_SEARCH_TIMEOUT_MS = 5_000
    private const val API_DETAIL_TIMEOUT_MS = 8_000
    private const val SEARCH_CACHE_TTL_MS = 15 * 60_000L

    internal data class SearchPage(val videos: List<NetworkVideo>, val page: Int, val hasNext: Boolean)
    private data class CachedSearch(val page: SearchPage, val fetchedAt: Long)

    private val searchCache = object : LinkedHashMap<String, CachedSearch>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedSearch>?): Boolean = size > 32
    }

    private val SITE_NAMES = listOf(
        "爱奇艺", "腾讯视频", "腾讯", "优酷", "芒果TV", "芒果", "哔哩哔哩", "bilibili", "B站",
        "搜狐视频", "搜狐", "乐视视频", "乐视", "PPTV聚力", "PPTV", "1905电影网", "1905",
        "土豆网", "土豆", "风行网", "风行", "西瓜视频", "咪咕视频", "咪咕", "AcFun"
    )
    private val SITE_PATTERN = SITE_NAMES.joinToString("|")

    fun searchVideos(query: String): List<NetworkVideo> {
        return searchVideos(query, 1)
    }

    fun searchVideos(query: String, page: Int): List<NetworkVideo> =
        searchPage(query, page).videos

    internal fun searchPage(query: String, page: Int): SearchPage =
        searchPage(query, page, ::getSearchResponse, System::currentTimeMillis)

    internal fun searchVideos(query: String, fetchBody: (String) -> String): List<NetworkVideo> =
        searchVideos(query, 1, fetchBody, System::currentTimeMillis)

    internal fun searchVideos(query: String, page: Int, fetchBody: (String) -> String): List<NetworkVideo> =
        searchVideos(query, page, fetchBody, System::currentTimeMillis)

    internal fun searchVideos(
        query: String,
        page: Int,
        fetchBody: (String) -> String,
        nowMillis: () -> Long
    ): List<NetworkVideo> = searchPage(query, page, fetchBody, nowMillis).videos

    internal fun searchPage(
        query: String,
        page: Int,
        fetchBody: (String) -> String,
        nowMillis: () -> Long
    ): SearchPage {
        val keyword = query.trim()
        if (keyword.isBlank()) return SearchPage(emptyList(), page.coerceAtLeast(1), false)
        val currentPage = page.coerceAtLeast(1)
        val cacheKey = "${keyword.lowercase()}|$currentPage"
        val cachedEntry = synchronized(searchCache) { searchCache[cacheKey] }
        val cached = cachedEntry?.page
        val cacheAge = cachedEntry?.let { nowMillis() - it.fetchedAt } ?: Long.MAX_VALUE
        if (cached != null && cached.videos.isNotEmpty() && cacheAge <= SEARCH_CACHE_TTL_MS) return cached
        val requestUrl = "$API?ac=list&wd=${URLEncoder.encode(keyword, "UTF-8")}&pg=$currentPage"
        val pagedResults = runCatching { parseSearchPageResponse(fetchBody(requestUrl), currentPage) }
            .onFailure { NetworkDiagnostics.warn("NetworkSearch", "all-network API search failed", it) }
            .getOrDefault(SearchPage(emptyList(), currentPage, false))
        val fresh = if (pagedResults.videos.isEmpty() && currentPage == 1) {
            val suggestUrl = "$SITE/index.php/ajax/suggest?mid=1&wd=${URLEncoder.encode(keyword, "UTF-8")}"
            runCatching { parseSearchPageResponse(fetchBody(suggestUrl), currentPage) }
                .onFailure { NetworkDiagnostics.warn("NetworkSearch", "all-network suggest fallback failed", it) }
                .getOrNull()
                ?.takeIf { it.videos.isNotEmpty() }
                ?: pagedResults
        } else pagedResults
        if (fresh.videos.isNotEmpty()) {
            synchronized(searchCache) { searchCache[cacheKey] = CachedSearch(fresh, nowMillis()) }
        }
        return if (fresh.videos.isNotEmpty()) fresh.copy(videos = fresh.videos.take(120))
        else cached ?: fresh
    }

    internal fun parseSearchResponse(body: String): List<NetworkVideo> = parseSearchPageResponse(body, 1).videos

    internal fun parseSearchPageResponse(body: String, requestedPage: Int): SearchPage {
        val payload = JSONObject(body)
        val rows = payload.optJSONArray("list")
            ?: payload.optJSONObject("data")?.optJSONArray("list")
            ?: return SearchPage(emptyList(), requestedPage.coerceAtLeast(1), false)
        val videos = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("id").ifBlank { row.optString("vod_id") }
            val title = row.optString("name")
                .ifBlank { row.optString("title") }
                .ifBlank { row.optString("vod_name") }
                .ifBlank { row.optString("vod_title") }
            if (id.isBlank() || title.isBlank()) return@mapNotNull null
            NetworkVideo(
                id = id,
                title = title,
                url = "$ENTRY?vodId=${URLEncoder.encode(id, "UTF-8")}",
                poster = httpsImage(row.optString("pic").ifBlank { row.optString("vod_pic") }),
                siteId = "wsyzy"
            )
        }.distinctBy(NetworkVideo::id)
        val metadata = payload.optJSONObject("data") ?: payload
        val currentPage = metadata.optInt("page", requestedPage).coerceAtLeast(1)
        val pageCount = metadata.optInt("pagecount", metadata.optInt("pageCount", 0))
        val limit = metadata.optInt("limit", metadata.optInt("pageSize", 0))
        val total = metadata.optInt("total", 0)
        val hasNext = when {
            pageCount > 0 -> currentPage < pageCount
            total > 0 && limit > 0 -> currentPage * limit < total
            limit > 0 -> rows.length() >= limit
            else -> false
        }
        return SearchPage(videos, currentPage, videos.isNotEmpty() && hasNext)
    }

    internal fun clearSearchCache() = synchronized(searchCache) { searchCache.clear() }

    private fun search(title: String): List<CloudWork> = searchVideos(title).map { video ->
        CloudWork(video.id, video.title, poster = video.poster)
    }

    fun fetchDetail(video: NetworkVideo): NetworkDetail {
        val record = fetchDetails(listOf(video.id))[video.id]
            ?: return NetworkDetail(video, video.description, emptyList())
        val episodes = record.episodes.mapIndexed { index, episode ->
            val playableUrl = episode.url.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
            NetworkEpisode(
                id = "${record.id}:$index",
                title = episode.name.ifBlank { "第${index + 1}集" },
                pageUrl = playableUrl
            )
        }
        val enriched = video.copy(
            title = video.title.ifBlank { record.id },
            description = listOf(record.typeName, record.year, record.remarks).filter(String::isNotBlank).joinToString(" · "),
            episodeCount = episodes.size,
            episodes = episodes
        )
        val groups = if (episodes.isEmpty()) emptyList() else listOf(NetworkEpisodeGroup("剧集", episodes))
        return NetworkDetail(enriched, enriched.description, groups)
    }

    suspend fun findEpisode(
        title: String,
        targetEpisode: Int,
        onChoice: (suspend (List<CloudChoice>) -> CloudChoice?)? = null
    ): CloudEpisode? = withContext(Dispatchers.IO) {
        // Require an explicit episode number and a high-confidence title match.
        // Ambiguous titles stay unresolved when no picker is available.
        if (targetEpisode <= 0) return@withContext null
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
        val details: Map<String, CloudRecord> = runCatching { fetchDetails(ranked.map { it.id }) }.getOrDefault(emptyMap())
        val viable = ranked.filter { work ->
            work.score >= 3 && details[work.id]?.episodes?.any { firstNumber(it.name) == targetEpisode } == true
        }
        // An optional explicit user choice may break a genuine same-title
        // ambiguity, but it must still contain the requested episode.
        hit = when {
            viable.size == 1 -> viable.single()
            viable.size > 1 -> {
                val choice = onChoice?.invoke(viable.map { CloudChoice(it.id, it.name, subtitleOf(details[it.id])) })
                viable.firstOrNull { it.id == choice?.id }
            }
            else -> null
        }
        if (hit == null) return@withContext null
        val work = hit ?: return@withContext null
        val record = details[work.id]
            ?: runCatching { fetchDetails(listOf(work.id)) }.getOrDefault(emptyMap())[work.id]
            ?: return@withContext null
        if (record.episodes.isEmpty()) return@withContext null
        selectExactEpisode(record.episodes, targetEpisode)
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
    private fun httpsImage(value: String): String = value.trim().let { image ->
        when {
            image.startsWith("//") -> "https:$image"
            image.startsWith("http://", ignoreCase = true) -> image.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
            else -> image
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

    internal fun selectExactEpisode(episodes: List<CloudEpisode>, targetEpisode: Int): CloudEpisode? =
        episodes.singleOrNull { firstNumber(it.name) == targetEpisode }

    private fun get(url: String): String = requestJson(url, API_DETAIL_TIMEOUT_MS)

    private fun getSearchResponse(url: String): String = requestJson(url, API_SEARCH_TIMEOUT_MS)

    private fun requestJson(url: String, timeoutMs: Int): String = Jsoup.connect(url)
        .userAgent(AGENT)
        .header("Referer", ENTRY)
        .header("Accept", "application/json,text/plain,*/*")
        .ignoreContentType(true)
        .maxBodySize(1_500_000)
        .timeout(timeoutMs)
        .execute()
        .body()
}
