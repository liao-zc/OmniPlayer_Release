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
    const val SITE = "https://api.juliang.live"
    const val API = "$SITE/api/provide/vod/"
    const val PLAYER = "https://wsyzy.vip/m3u8/?url="
    private const val REFERER = "https://wsyzy.vip/"
    private const val AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    private const val MEDIA_EXTENSIONS = ".mp4,.m3u8,.mpd,.webm,.mkv,.ts,.flv"
    private const val API_SEARCH_TIMEOUT_MS = 25_000
    private const val API_DETAIL_TIMEOUT_MS = 20_000
    private const val SEARCH_CACHE_TTL_MS = 15 * 60_000L
    private const val SEARCH_PAGE_SIZE = 8

    internal data class SearchPage(val videos: List<NetworkVideo>, val page: Int, val hasNext: Boolean)
    private data class CachedSearch(val videos: List<NetworkVideo>, val fetchedAt: Long)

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
        searchPageUsingResults(
            query,
            page,
            { target -> parseSearchResults(getSearchResponse(target)) },
            System::currentTimeMillis
        )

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
    ): SearchPage = searchPageUsingResults(query, page, { target ->
        parseSearchResults(fetchBody(target))
    }, nowMillis)

    private fun searchPageUsingResults(
        query: String,
        page: Int,
        fetchResults: (String) -> List<NetworkVideo>,
        nowMillis: () -> Long
    ): SearchPage {
        val keyword = query.trim()
        if (keyword.isBlank()) return SearchPage(emptyList(), page.coerceAtLeast(1), false)
        val currentPage = page.coerceAtLeast(1)
        val cacheKey = keyword.lowercase()
        val cachedEntry = synchronized(searchCache) { searchCache[cacheKey] }
        val cached = cachedEntry?.videos
        val cacheAge = cachedEntry?.let { nowMillis() - it.fetchedAt } ?: Long.MAX_VALUE
        if (!cached.isNullOrEmpty() && cacheAge <= SEARCH_CACHE_TTL_MS) return pageOf(cached, currentPage)
        // Keep the API page large enough to serve the app's eight-card pages from cache.
        val searchUrl = "$API?ac=list&pg=$currentPage&wd=${encodeQuery(keyword)}&limit=100"
        val fresh = runCatching { fetchResults(searchUrl).distinctBy(NetworkVideo::id).take(120) }
            .onFailure { NetworkDiagnostics.warn("NetworkSearch", "shared VOD catalog search failed", it) }
            .getOrDefault(emptyList())
        if (fresh.isNotEmpty()) {
            synchronized(searchCache) { searchCache[cacheKey] = CachedSearch(fresh, nowMillis()) }
        }
        return pageOf(fresh.ifEmpty { cached.orEmpty() }, currentPage)
    }

    private fun pageOf(videos: List<NetworkVideo>, page: Int): SearchPage {
        val currentPage = page.coerceAtLeast(1)
        val start = (currentPage - 1) * SEARCH_PAGE_SIZE
        return SearchPage(
            videos = videos.drop(start).take(SEARCH_PAGE_SIZE),
            page = currentPage,
            hasNext = start + SEARCH_PAGE_SIZE < videos.size
        )
    }

    internal fun parseSearchResponse(body: String): List<NetworkVideo> = parseSearchResults(body)

    internal fun parseSearchPageResponse(body: String, requestedPage: Int): SearchPage =
        pageOf(parseSearchResults(body), requestedPage)

    internal fun recommendationPage(page: Int = 1): SearchPage = recommendationPage(page) { url -> getSearchResponse(url) }

    internal fun recommendationPage(page: Int, fetchBody: (String) -> String): SearchPage {
        val currentPage = page.coerceAtLeast(1)
        val url = "$API?ac=list&pg=$currentPage&limit=100"
        val payload = JSONObject(fetchBody(url))
        val videos = parseSearchResults(payload.toString())
        return SearchPage(videos, currentPage, currentPage < payload.optInt("pagecount", currentPage))
    }

    private fun parseSearchResults(body: String): List<NetworkVideo> {
        val payload = JSONObject(body)
        val rows = payload.optJSONArray("list")
            ?: payload.optJSONObject("data")?.optJSONArray("list")
            ?: return emptyList()
        return (0 until rows.length()).mapNotNull { index ->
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
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    internal fun clearSearchCache() = synchronized(searchCache) { searchCache.clear() }

    private fun search(title: String): List<CloudWork> = searchVideos(title).map { video ->
        CloudWork(video.id, video.title, poster = video.poster)
    }

    fun fetchDetail(video: NetworkVideo): NetworkDetail {
        var record = runCatching { fetchDetails(listOf(video.id))[video.id] }
            .onFailure { NetworkDiagnostics.warn("NetworkCloudDetail", "catalog detail lookup failed", it) }
            .getOrNull()
        if (record?.playbackGroups.isNullOrEmpty()) {
            val recovered = fetchExactTitleDetail(video)
            if (recovered != null) record = recovered
        }
        val resolvedRecord = record ?: return NetworkDetail(video, video.description, emptyList())
        val seenPlaybackUrls = mutableSetOf<String>()
        val groups = resolvedRecord.playbackGroups.flatMapIndexed { groupIndex, group ->
            group.episodes.flatMapIndexed { episodeIndex, episode ->
                val playableUrl = episode.url.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
                val title = episode.name.ifBlank { "第${episodeIndex + 1}集" }
                val alternatives = if (isDirectMedia(playableUrl)) emptyList() else runCatching {
                    val page = NetworkHttp.connect(playableUrl)
                        .ignoreContentType(true)
                        .maxBodySize(1_000_000)
                        .timeout(12_000)
                        .get()
                        .outerHtml()
                    parsePlaybackPageSources(page)
                }.onFailure { NetworkDiagnostics.warn("NetworkPlayback", "catalog playback page source extraction failed", it) }
                    .getOrDefault(emptyList())
                    .filter { seenPlaybackUrls.add(it.url) }
                if (alternatives.isEmpty()) {
                    seenPlaybackUrls.add(playableUrl)
                    listOf(NetworkEpisodeGroup(group.name, listOf(NetworkEpisode(
                        id = "${resolvedRecord.id}:$groupIndex:$episodeIndex",
                        title = title,
                        pageUrl = playableUrl
                    ))))
                } else {
                    alternatives.mapIndexed { alternativeIndex, source ->
                        NetworkEpisodeGroup("${group.name} · ${source.name}", listOf(NetworkEpisode(
                            id = "${resolvedRecord.id}:$groupIndex:$episodeIndex:$alternativeIndex",
                            title = title,
                            pageUrl = source.url
                        )))
                    }
                }
            }
        }
        val primaryEpisodes = groups.firstOrNull()?.episodes.orEmpty()
        val enriched = video.copy(
            title = video.title.ifBlank { resolvedRecord.id },
            description = listOf(resolvedRecord.typeName, resolvedRecord.year, resolvedRecord.remarks).filter(String::isNotBlank).joinToString(" · "),
            episodeCount = primaryEpisodes.size,
            episodes = primaryEpisodes
        )
        return NetworkDetail(enriched, enriched.description, groups)
    }

    private fun fetchExactTitleDetail(video: NetworkVideo): CloudRecord? {
        val requestedTitle = normalizeDetailTitle(video.title)
        if (requestedTitle.length < 2) return null
        val candidates = runCatching { searchVideos(video.title) }
            .onFailure { NetworkDiagnostics.warn("NetworkCloudDetail", "exact-title detail recovery search failed", it) }
            .getOrDefault(emptyList())
            .filter { normalizeDetailTitle(it.title) == requestedTitle && it.id != video.id }
            .take(8)
        if (candidates.isEmpty()) return null
        val details = runCatching { fetchDetails(candidates.map(NetworkVideo::id)) }
            .onFailure { NetworkDiagnostics.warn("NetworkCloudDetail", "exact-title detail recovery failed", it) }
            .getOrDefault(emptyMap())
        return candidates.firstNotNullOfOrNull { candidate ->
            details[candidate.id]?.takeIf { it.playbackGroups.any { group -> group.episodes.isNotEmpty() } }
        }
    }

    private fun normalizeDetailTitle(value: String): String =
        value.lowercase().filter(Char::isLetterOrDigit)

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

    /** Find a standalone clip only when its work title or sole episode title matches exactly. */
    suspend fun findExactTitleEpisode(title: String, seriesTitle: String = ""): CloudEpisode? = withContext(Dispatchers.IO) {
        val requestedKey = episodeTitleKey(title)
        if (requestedKey.length < 5) return@withContext null
        val candidates = exactTitleSearchQueries(title, seriesTitle)
            .flatMap { query -> runCatching { search(query) }.getOrDefault(emptyList()) }
            .distinctBy(CloudWork::id)
        if (candidates.isEmpty()) return@withContext null
        val ranked = candidates.take(SEARCH_PAGE_SIZE * 2)
        val records = runCatching { fetchDetails(ranked.map { it.id }) }.getOrDefault(emptyMap())
        val matches = ranked.flatMap { work ->
            val record = records[work.id] ?: return@flatMap emptyList()
            val workTitleMatches = hasExactEpisodeTitleIdentity(work.name, title)
            val matchingEpisodes = record.episodes.filter { hasExactEpisodeTitleIdentity(it.name, title) }
            when {
                matchingEpisodes.isNotEmpty() -> matchingEpisodes
                workTitleMatches && record.episodes.size == 1 -> listOf(record.episodes.single().copy(name = work.name))
                else -> emptyList()
            }
        }.distinctBy(CloudEpisode::url)
        matches.singleOrNull()
    }

    internal fun exactTitleSearchQueries(title: String, seriesTitle: String): List<String> =
        listOf(title.trim(), seriesTitle.trim())
            .filter { it.length >= 2 }
            .distinctBy(String::lowercase)

    internal fun hasExactEpisodeTitleIdentity(candidate: String, requested: String): Boolean {
        val candidateKey = episodeTitleKey(candidate)
        val requestedKey = episodeTitleKey(requested)
        return requestedKey.length >= 5 && candidateKey == requestedKey
    }

    private fun episodeTitleKey(value: String): String = value
        .lowercase()
        .replace(Regex("[《》【】「」『』\\s\\p{Punct}，。！？、：；（）【】]"), "")
        .replace(Regex("在线观看|高清正版|免费观看|完整版|正片|预告|全集"), "")
        .filter(Char::isLetterOrDigit)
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
        return parseEpisodeLine(playUrl)
    }

    internal fun parseEpisodeGroups(playFrom: String, playUrl: String): List<CloudPlaybackGroup> {
        if (playUrl.isBlank()) return emptyList()
        val names = playFrom.split("\$\$\$")
        return playUrl.split("\$\$\$").mapIndexedNotNull { index, line ->
            val episodes = parseEpisodeLine(line)
            if (episodes.isEmpty()) return@mapIndexedNotNull null
            CloudPlaybackGroup(names.getOrNull(index)?.takeIf(String::isNotBlank) ?: "线路${index + 1}", episodes)
        }
    }

    internal data class PlaybackPageSource(val name: String, val url: String)

    internal fun parsePlaybackPageSources(body: String): List<PlaybackPageSource> {
        val sourcePattern = Regex("""\"id\":\"([^\"]+)\",\"url\":\"(https?://[^\"]+)\",\"label\":\"([^\"]*)\"""")
        return sourcePattern.findAll(body).mapNotNull { match ->
            val name = match.groupValues[3].ifBlank { match.groupValues[1] }
            val url = match.groupValues[2].replace("\\u0026", "&").replace("\\/", "/")
            url.takeIf(::isDirectMedia)?.let { PlaybackPageSource(name, it) }
        }.distinctBy(PlaybackPageSource::url).toList()
    }

    private fun parseEpisodeLine(playUrl: String): List<CloudEpisode> = playUrl.split('#').mapNotNull { part ->
            val split = part.indexOf('$')
            val name = if (split > 0) part.substring(0, split) else ""
            val url = if (split > 0) part.substring(split + 1) else part
            if (url.startsWith("http://", true) || url.startsWith("https://", true)) CloudEpisode(name, url) else null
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
                parseEpisodeGroups(row.optString("vod_play_from"), row.optString("vod_play_url"))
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
