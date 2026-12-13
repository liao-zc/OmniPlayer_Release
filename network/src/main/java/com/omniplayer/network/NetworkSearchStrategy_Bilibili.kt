package com.omniplayer.network

import com.omniplayer.network.NetworkSiteSearchAdapters.PublicMediaTracks
import com.omniplayer.network.NetworkSiteSearchAdapters.clean
import com.omniplayer.network.NetworkSiteSearchAdapters.encodeQuery
import com.omniplayer.network.NetworkSiteSearchAdapters.enc
import com.omniplayer.network.NetworkSiteSearchAdapters.episodeNumber
import com.omniplayer.network.NetworkSiteSearchAdapters.firstText
import com.omniplayer.network.NetworkSiteSearchAdapters.getJson
import com.omniplayer.network.NetworkSiteSearchAdapters.hasNextSearchPage
import com.omniplayer.network.NetworkSiteSearchAdapters.https
import com.omniplayer.network.NetworkSiteSearchAdapters.isVipEpisode
import com.omniplayer.network.NetworkSiteSearchAdapters.officialEpisodeCount
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkVideo
import org.json.JSONArray
import org.json.JSONObject

/** Owns Bilibili search, multipart/season episode hydration and public-media resolution. */
internal object NetworkSearchStrategy_Bilibili {
    /** Single source of truth for this site's public search, episode and public-media rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes,
        publicMedia = { episode, _ -> resolvePublicMedia(episode) }
    )

    /** This site's DOM rules; shared by HTML search and detail parsing. */
    internal val siteRules = NetworkSiteRules(
        searchCards = ".bili-video-card, .video-item, .video-list .video, .video-list .item, [class*=video-card]",
        titleSelectors = ".bili-video-card__info--tit, .title, [class*=title], h3, img[alt], a[title]",
        posterSelectors = ".bili-video-card__image img, .cover img, img[data-src], img[src]",
        detailTitleSelectors = ".video-info-title, .media-title, h1, [class*=title]",
        episodeSelectors = "#multi_page a[href], .video-pod__list a[href], .list-box a[href], $NETWORK_COMMON_EPISODE_SELECTORS",
        mediaSelectors = "video[src], video source[src], .bpx-player-video-wrap video[src], $NETWORK_COMMON_MEDIA_SELECTORS"
    )

    /** Bilibili owns DASH tracks, AV page links and navigation-label filtering. */
    internal val detailPolicy = object : NetworkSiteDetailPolicy {
        override fun filterEpisodes(video: NetworkVideo, episodes: List<NetworkEpisode>): List<NetworkEpisode> =
            filterTransportEpisodes(episodes)

        override fun isSearchVideoPath(path: String): Boolean =
            Regex("/video/BV[0-9A-Za-z]+").containsMatchIn(path) ||
                Regex("/bangumi/play/(?:ss|ep)\\d+").containsMatchIn(path)

        override fun episodeTargetOverride(
            value: JSONObject,
            pageUrl: String,
            expectedCollectionId: String,
            currentTarget: String,
            isEpisode: Boolean
        ): String? {
            if (currentTarget.isNotBlank() || !isEpisode || !value.has("page")) return null
            val pageNumber = value.optInt("page", 0)
            val bvid = Regex("BV[0-9A-Za-z]+").find(pageUrl)?.value ?: return null
            return if (pageNumber > 0) "https://www.bilibili.com/video/$bvid/?p=$pageNumber" else null
        }

        override fun publicTracks(episode: NetworkEpisode): PublicMediaTracks = resolveBilibiliPublicTracks(episode)
    }

    internal fun filterTransportEpisodes(episodes: List<NetworkEpisode>): List<NetworkEpisode> =
        episodes.filterNot { episode ->
            NetworkCatalog.isGroupedEpisodeLabel(episode.title) ||
                isBilibiliTransportChunkTitle(episode.title)
        }

    private val bilibiliViewCache = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup =
        NetworkSiteSearchAdapters.EpisodeLookup(fetchBilibiliEpisodes(video))

    fun resolvePublicMedia(episode: NetworkEpisode): String = resolveBilibiliPublicMedia(episode)

    internal fun mediaSearchApiUrl(query: String, page: Int = 1): String =
        "https://api.bilibili.com/x/web-interface/search/type?search_type=media_bangumi&page=${page.coerceAtLeast(1)}&keyword=${encodeQuery(query)}"

    internal fun videoSearchApiUrl(query: String, page: Int = 1): String =
        "https://api.bilibili.com/x/web-interface/search/all/v2?keyword=${encodeQuery(query)}&page=${page.coerceAtLeast(1)}"

    fun searchPage(query: String, page: Int): NetworkSiteSearchAdapters.SearchPage {
        val referer = "https://www.bilibili.com/"
        val mediaPayload = runCatching { getJson(mediaSearchApiUrl(query, page), referer) }.getOrNull()
        val allPayload = runCatching { getJson(videoSearchApiUrl(query, page), referer) }.getOrNull()
        val media = mediaPayload?.let(::parseBilibiliMediaSearch).orEmpty()
        val all = allPayload?.let(::parseBilibili).orEmpty()
        val results = (media + all).distinctBy { it.url }
        val hasNext = listOfNotNull(mediaPayload, allPayload).any { payload ->
            val count = payload.optJSONObject("data")?.optJSONArray("result")?.length()
                ?: payload.optJSONObject("data")?.optJSONArray("items")?.length() ?: 0
            hasNextSearchPage(payload, page, count, 20)
        }
        return NetworkSiteSearchAdapters.SearchPage(results, hasNext)
    }

    /** Uses Bilibili's public popular feed for stable home cards instead of scraping action labels. */
    fun recommendationPage(page: Int): NetworkSiteSearchAdapters.SearchPage {
        val payload = getJson(
            "https://api.bilibili.com/x/web-interface/popular?ps=20&pn=${page.coerceAtLeast(1)}",
            "https://www.bilibili.com/"
        )
        val data = payload.optJSONObject("data")
        val currentPage = data?.optInt("no", page) ?: page
        val pageSize = data?.optInt("num", 20) ?: 20
        val total = data?.optInt("total", 0) ?: 0
        val videos = parseBilibiliPopular(payload)
        return NetworkSiteSearchAdapters.SearchPage(
            videos,
            hasNext = total > 0 && currentPage * pageSize < total
        )
    }

    internal fun parseBilibiliPopular(json: JSONObject): List<NetworkVideo> {
        val rows = json.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val bvid = row.optString("bvid").trim()
                val title = clean(row.optString("title").replace(Regex("<[^>]+>"), ""))
                if (!bvid.matches(Regex("BV[0-9A-Za-z]+")) || title.isBlank()) continue
                val target = "https://www.bilibili.com/video/$bvid/"
                add(
                    NetworkVideo(
                        id = "bilibili:$bvid",
                        title = title,
                        url = target,
                        poster = https(row.optString("pic")),
                        description = clean(row.optString("desc")),
                        episodeCount = 0,
                        durationSeconds = row.optString("duration").let(NetworkSearchResultPolicy::parseDurationSeconds),
                        siteId = "bilibili",
                        searchSiteId = "bilibili"
                    )
                )
            }
        }.distinctBy(NetworkVideo::url)
    }

    internal fun parseBilibili(json: JSONObject): List<NetworkVideo> {
        val groups = json.optJSONObject("data")?.optJSONArray("result") ?: return emptyList()
        return buildList {
            for (groupIndex in 0 until groups.length()) {
                val group = groups.optJSONObject(groupIndex) ?: continue
                if (group.optString("result_type") !in setOf("video", "media_bangumi", "media_ft")) continue
                val items = group.optJSONArray("data") ?: continue
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val media = item.optJSONObject("media") ?: item.optJSONObject("season")
                    val title = clean(firstText(item, "title", "name", "org_title").ifBlank { firstText(media, "title", "name", "org_title") })
                    val bvid = firstText(item, "bvid").ifBlank { firstText(media, "bvid") }
                    val seasonId = firstText(item, "season_id", "seasonId", "media_id", "mediaId", "ssid")
                        .ifBlank { firstText(media, "season_id", "seasonId", "media_id", "mediaId", "ssid") }
                    // Bilibili media_bangumi search cards commonly expose goto_url rather than
                    // arcurl/url. Keep a canonical public detail URL if only an ID is returned.
                    val resultType = group.optString("result_type")
                    val resultUrl = https(firstText(item, "arcurl", "url", "goto_url", "share_url")
                        .ifBlank { firstText(media, "arcurl", "url", "link", "goto_url", "share_url") })
                    // A regular multi-part video may also carry an unrelated season id.
                    // The result type must decide which official detail route owns it.
                    val target = when {
                        resultType == "video" && bvid.isNotBlank() -> "https://www.bilibili.com/video/$bvid"
                        resultUrl.isNotBlank() -> resultUrl
                        seasonId.isNotBlank() -> "https://www.bilibili.com/bangumi/play/ss$seasonId"
                        bvid.isNotBlank() -> "https://www.bilibili.com/video/$bvid"
                        else -> ""
                    }
                    if (title.isBlank() || !target.startsWith("https://")) continue
                    val id = bvid.ifBlank { seasonId }.ifBlank { target.substringAfterLast('/') }
                    val posterRaw = firstText(item, "pic", "cover").ifBlank { firstText(media, "pic", "cover") }
                    val poster = posterRaw.let { if (it.startsWith("//")) "https:$it" else https(it) }
                    val episodes = (parseBilibiliSearchEpisodes(item, bvid) + parseBilibiliSearchEpisodes(media, bvid))
                        .distinctBy { it.pageUrl }
                    val rawEpisodeRows = sequenceOf(item, media).filterNotNull()
                        .flatMap { source -> listOf("episodes", "eps", "episode_list", "episodeList", "pages")
                            .flatMap { key -> source.optJSONArray(key)?.let { rows ->
                                (0 until rows.length()).mapNotNull(rows::optJSONObject)
                            }.orEmpty() } }
                        .toList()
                    val onlyTransportChunks = resultType == "video" && rawEpisodeRows.isNotEmpty() &&
                        rawEpisodeRows.all { row -> isBilibiliTransportChunkTitle(
                            firstText(row, "index_title", "long_title", "part", "title", "name", "label")
                        ) }
                    val declaredCount = sequenceOf(item, media).filterNotNull()
                        .flatMap { source -> sequenceOf("episode_count", "episodeCount", "episodes_count", "videos", "video_count", "total_count").map { source.optInt(it, 0) } }
                        .firstOrNull { it > 0 }
                        ?: if (resultType != "video") {
                            sequenceOf(item, media).filterNotNull()
                                .mapNotNull { source -> source.optString("index_show").takeIf(String::isNotBlank)?.let(::officialEpisodeCount) }
                                .firstOrNull { it > 0 } ?: 0
                        } else 0
                    val cardVip = NetworkAccessMetadata.hasExplicitVipFlag(item) ||
                        (media != null && NetworkAccessMetadata.hasExplicitVipFlag(media))
                    val sortMetadata = NetworkSearchResultPolicy.metadata(item)
                    val supplementary = NetworkSearchResultPolicy.isSupplementaryResult(item, title)
                    add(NetworkVideo(
                        "bilibili:$id", title, target, poster, clean(firstText(item, "desc", "description").ifBlank { firstText(media, "desc", "description") }),
                        // Search-card episode arrays can be short previews. Keep only
                        // the total advertised by the season metadata.
                        episodeCount = if (onlyTransportChunks || supplementary) 0 else declaredCount,
                        siteId = "bilibili", episodes = if (supplementary) emptyList() else episodes,
                        episodeCollectionId = seasonId.takeIf { resultType != "video" && !supplementary }.orEmpty(),
                        vipRequired = cardVip,
                        publishedAtMs = sortMetadata.publishedAtMs,
                        sizeBytes = sortMetadata.sizeBytes,
                        durationSeconds = NetworkSearchResultPolicy.parseDurationSeconds(item.opt("duration")),
                        isOfficialCollection = resultType != "video" && !supplementary,
                        isSupplementary = supplementary
                    ))
                }
            }
        }.distinctBy { it.url }
    }

    /** Bilibili search cards expose season episodes under different keys, often only five preview rows. */
    internal fun parseBilibiliSearchEpisodes(item: JSONObject?, bvidHint: String = ""): List<NetworkEpisode> {
        val arrays = listOf("episodes", "eps", "episode_list", "episodeList", "pages")
            .mapNotNull { item?.optJSONArray(it) }
        val rows = linkedMapOf<String, NetworkEpisode>()
        arrays.forEach { entries ->
            for (index in 0 until entries.length()) {
                val row = entries.optJSONObject(index) ?: continue
                val pageNo = row.optInt("page", index + 1).coerceAtLeast(1)
                val epId = firstText(row, "ep_id", "epid", "id")
                val bvid = firstText(row, "bvid", "bv_id").ifBlank { bvidHint }
                val url = https(firstText(row, "url", "link", "share_url", "shareUrl", "web_url", "long_url"))
                    .ifBlank {
                        when {
                            epId.isNotBlank() -> "https://www.bilibili.com/bangumi/play/ep$epId"
                            bvid.isNotBlank() -> "https://www.bilibili.com/video/$bvid/?p=$pageNo"
                            else -> ""
                        }
                    }
                val title = clean(firstText(row, "index_title", "long_title", "part", "title", "name", "label"))
                if (title.isBlank() || !url.startsWith("https://") || isBilibiliNavigationTitle(title) ||
                    isBilibiliTransportChunkTitle(title)
                ) continue
                val id = firstText(row, "cid", "ep_id", "epid", "id").ifBlank { "$bvid:$pageNo" }
                val episode = NetworkEpisode("bilibili:$id", title.take(120), url, isVipEpisode(row), NetworkAccessMetadata.hasAccessClassification(row))
                rows.putIfAbsent(url.substringBefore('#'), episode)
            }
        }
        return rows.values.toList()
    }

    private fun isBilibiliNavigationTitle(value: String): Boolean {
        val title = value.trim().lowercase().filterNot(Char::isWhitespace)
        return title in setOf("\u66f4\u591a", "\u5168\u90e8", "\u5c55\u5f00", "\u5c55\u5f00\u5168\u90e8", "\u67e5\u770b\u5168\u90e8", "\u4e0b\u4e00\u9875", "\u4e0a\u4e00\u9875") ||
            title.startsWith("\u66f4\u591a") || title.startsWith("\u5c55\u5f00") || title.startsWith("\u67e5\u770b\u5168\u90e8") ||
            title.contains("\u5168\u90e8") || title.startsWith("\u4e0b\u4e00\u9875") || title.startsWith("\u4e0a\u4e00\u9875")
    }

    internal fun isBilibiliTransportChunkTitle(value: String): Boolean = Regex(
        "^\\d{8}-\\d{6}-.+-\\d{3}-\\d{2}\\.\\d{2}\\.\\d{2}\\.\\d{3}-\\d{2}\\.\\d{2}\\.\\d{2}\\.\\d{3}$"
    ).matches(value.trim())

    internal fun parseBilibiliMediaSearch(json: JSONObject): List<NetworkVideo> {
        if (json.optInt("code", -1) != 0) return emptyList()
        val rows = json.optJSONObject("data")?.optJSONArray("result") ?: return emptyList()
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val media = row.optJSONObject("media") ?: row.optJSONObject("season")
                val title = clean(firstText(row, "title", "org_title", "season_title")
                    .ifBlank { firstText(media, "title", "org_title", "season_title") })
                val seasonId = firstText(row, "season_id", "seasonId", "ssid", "media_id", "mediaId")
                    .ifBlank { firstText(media, "season_id", "seasonId", "ssid", "media_id", "mediaId") }
                val target = https(firstText(row, "link", "url", "goto_url", "arcurl")
                    .ifBlank { firstText(media, "link", "url", "goto_url", "arcurl") })
                    .ifBlank { seasonId.takeIf(String::isNotBlank)?.let { "https://www.bilibili.com/bangumi/play/ss$it" }.orEmpty() }
                if (title.isBlank() || seasonId.isBlank() || !target.startsWith("https://")) continue
                val previewEpisodes = (parseBilibiliSearchEpisodes(row) + parseBilibiliSearchEpisodes(media))
                    .distinctBy { it.pageUrl }
                val episodeCount = sequenceOf(row, media).filterNotNull()
                    .flatMap { source -> sequenceOf("episode_count", "episodeCount", "eps_count", "ep_size", "total_count").map { source.optInt(it, 0) } }
                    .firstOrNull { it > 0 }
                    ?: sequenceOf(row, media).filterNotNull()
                        .mapNotNull { source -> source.optString("index_show").takeIf(String::isNotBlank)?.let(::officialEpisodeCount) }
                        .firstOrNull { it > 0 }
                    ?: 0
                val id = firstText(row, "season_id", "media_id", "id").ifBlank { seasonId }
                val posterRaw = firstText(row, "cover", "pic").ifBlank { firstText(media, "cover", "pic") }
                val poster = posterRaw.let { if (it.startsWith("//")) "https:$it" else https(it) }
                val sortMetadata = NetworkSearchResultPolicy.metadata(row)
                val supplementary = NetworkSearchResultPolicy.isSupplementaryResult(row, title)
                add(NetworkVideo(
                    id = "bilibili:$id", title = title, url = target, poster = poster,
                    description = clean(firstText(row, "desc", "description").ifBlank { firstText(media, "desc", "description") }),
                    episodeCount = if (supplementary) 0 else episodeCount, siteId = "bilibili",
                    episodes = if (supplementary) emptyList() else previewEpisodes,
                    episodeCollectionId = if (supplementary) "" else seasonId,
                    publishedAtMs = sortMetadata.publishedAtMs,
                    sizeBytes = sortMetadata.sizeBytes,
                    durationSeconds = NetworkSearchResultPolicy.parseDurationSeconds(row.opt("duration")),
                    isOfficialCollection = !supplementary,
                    isSupplementary = supplementary
                ))
            }
        }.distinctBy { it.url }
    }

    /** Public Bilibili view metadata exposes every part of a multipart video. */
    internal fun fetchBilibiliEpisodes(video: NetworkVideo): List<NetworkEpisode> {
        var seasonEpisodes = emptyList<NetworkEpisode>()
        val seasonId = Regex("(?:/bangumi/play/ss|/media/md|season_id=|media_id=)(\\d+)", RegexOption.IGNORE_CASE)
            .find(video.url)?.groupValues?.getOrNull(1)
            ?: video.episodeCollectionId.filter(Char::isDigit).takeIf(String::isNotBlank)
        if (seasonId != null) {
            val seasonPayloads = sequenceOf(
                "https://api.bilibili.com/pgc/view/web/season?season_id=${enc(seasonId)}",
                "https://api.bilibili.com/pgc/view/web/season?media_id=${enc(seasonId)}"
            ).mapNotNull { url ->
                runCatching { getJson(url, "https://www.bilibili.com/") }
                    .onFailure { NetworkDiagnostics.warn("NetworkEpisodeBilibiliSeason", "request failed: $url", it) }
                    .getOrNull()
            }
                .filter {
                    it.optInt("code", -1) == 0 &&
                        (it.optJSONObject("result")?.optJSONArray("episodes") != null || it.optJSONObject("data")?.optJSONArray("episodes") != null)
                }
                .toList()
            seasonPayloads.forEach { seasonPayload ->
                val seasonData = seasonPayload.optJSONObject("result") ?: seasonPayload.optJSONObject("data")
                seasonData?.optString("season_id")?.takeIf(String::isNotBlank)?.let { bilibiliViewCache["season:$it"] = seasonPayload }
                parseBilibiliEpisodes(seasonPayload).forEach { episode ->
                    Regex("/ep(\\d+)").find(episode.pageUrl)?.groupValues?.getOrNull(1)
                        ?.let { bilibiliViewCache["ep:$it"] = seasonPayload }
                }
            }
            seasonEpisodes = mergeBilibiliEpisodeLists(seasonPayloads.map { parseBilibiliEpisodes(it) })
            NetworkDiagnostics.info(
                "NetworkSearchBilibili",
                "series title=${video.title} url=${video.url.substringBefore('?')} declared=${video.episodeCount} season=$seasonId seasonResponses=${seasonPayloads.size} seasonEpisodes=${seasonEpisodes.size}"
            )
            if (seasonEpisodes.size >= video.episodeCount.coerceAtLeast(1)) {
                return expandBilibiliEpisodeRanges(seasonEpisodes, video.episodeCount, ::fetchBilibiliEpisodeRangeView)
            }
            if (seasonEpisodes.isEmpty()) {
                NetworkDiagnostics.warn("NetworkEpisodeBilibiliSeason", "season=$seasonId public API returned no usable payload")
            }
        }
        val bvid = Regex("BV[0-9A-Za-z]+").find(video.url)?.value
        val aid = Regex("(?:av|aid=)(\\d+)", RegexOption.IGNORE_CASE).find(video.url)?.groupValues?.getOrNull(1)
        if (bvid == null && aid == null) {
            return expandBilibiliEpisodeRanges(seasonEpisodes, video.episodeCount, ::fetchBilibiliEpisodeRangeView)
        }

        // Search can return an av collection without a BV id. The web view API
        // is intermittently unavailable for those older collection URLs, so
        // retry the same public metadata through the official Android API and
        // the web detail endpoint. No login-only API or signature is used.
        val payloads = bilibiliViewRequestUrls(bvid, aid).asSequence()
            .mapNotNull { url -> runCatching { getJson(url, "https://www.bilibili.com/") }.getOrNull() }
            .mapNotNull { response ->
                val parsed = parseBilibiliEpisodes(response, bvid)
                parsed.takeIf { it.isNotEmpty() }?.let { response to it }
            }
            .toList()
        NetworkDiagnostics.info(
            "NetworkSearchBilibili",
            "ugc title=${video.title} url=${video.url.substringBefore('?')} declared=${video.episodeCount} bvid=${bvid.orEmpty()} aid=${aid.orEmpty()} responses=${payloads.map { it.second.size }}"
        )
        val payload = payloads.maxByOrNull { it.second.size }
        if (payload == null) {
            return expandBilibiliEpisodeRanges(seasonEpisodes, video.episodeCount, ::fetchBilibiliEpisodeRangeView)
        }
        if (video.episodeCount > 0) {
            val exactVideoPages = payloads.asSequence()
                .map { (response, _) -> parseBilibiliVideoPages(response, bvid) }
                .firstOrNull { pages -> pages.size == video.episodeCount && pages.map { it.pageUrl }.distinct().size == video.episodeCount }
            if (exactVideoPages != null) return exactVideoPages
        }
        val response = payload.first
        val episodes = mergeBilibiliEpisodeLists(listOf(seasonEpisodes, payloads.flatMap { it.second }))
        val responseData = response.optJSONObject("data") ?: response.optJSONObject("result")
        val normalizedView = responseData?.let(::unwrapBilibiliViewData)
        val resolvedBvid = normalizedView?.optString("bvid").orEmpty().ifBlank { bvid.orEmpty() }
        if (resolvedBvid.isNotBlank() && response.optInt("code", -1) == 0 && normalizedView != null) {
            // Store a canonical view response: playback-by-page reads data.pages
            // and must work regardless of which public endpoint supplied it.
            val canonical = JSONObject().put("code", 0).put("data", normalizedView)
            bilibiliViewCache[resolvedBvid] = canonical
            bvid?.let { bilibiliViewCache[it] = canonical }
        }
        return expandBilibiliEpisodeRanges(episodes, video.episodeCount, ::fetchBilibiliEpisodeRangeView)
    }

    private data class BilibiliEpisodeRange(val first: Int, val last: Int) {
        val size: Int get() = last - first + 1
    }

    /** Expand grouped collection cards only when the official video exposes the exact matching page count. */
    internal fun expandBilibiliEpisodeRanges(
        episodes: List<NetworkEpisode>,
        expectedCount: Int,
        loadVideoView: (String) -> JSONObject?
    ): List<NetworkEpisode> {
        val ranges = episodes.map { episode -> episode to parseBilibiliEpisodeRange(episode.title) }
        val groupedRows = ranges.mapNotNull { it.second }
        if (groupedRows.isEmpty() || expectedCount <= 0 ||
            groupedRows.sumOf(BilibiliEpisodeRange::size) + (ranges.size - groupedRows.size) != expectedCount) return episodes
        val coveredNumbers = groupedRows.flatMap { it.first..it.last }
        if (coveredNumbers.distinct().size != coveredNumbers.size ||
            coveredNumbers.any { it !in 1..expectedCount }) return episodes

        val expanded = mutableListOf<NetworkEpisode>()
        for ((group, range) in ranges) {
            if (range == null) {
                expanded += group
                continue
            }
            val bvid = Regex("BV[0-9A-Za-z]+").find(group.pageUrl)?.value ?: return episodes
            val payload = loadVideoView(bvid) ?: return episodes
            val pages = parseBilibiliEpisodes(payload, bvid)
            if (pages.size != range.size || pages.map { it.pageUrl }.distinct().size != range.size) return episodes
            val pageNumbers = pages.map { page ->
                Regex("[?&]p=(\\d+)").find(page.pageUrl)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: episodeNumber(page.title)
            }
            if (pageNumbers.any { it == null } || pageNumbers.filterNotNull() != (1..range.size).toList()) return episodes

            val titlePrefix = group.title.replace(
                Regex("\\s*\\d{1,3}\\s*[-\\uFF0D\\u2013\\u2014~\\uFF5E\\u81F3\\u5230]\\s*\\d{1,3}(?:\\s*(?:\\u96C6|\\u671F|\\u8BDD|\\u8A71))?\\s*$"), ""
            ).trim().trimEnd('-', '\uFF0D', '\u2013', '\u2014', ' ', '\u7B2C')
            pages.forEachIndexed { index, page ->
                val number = range.first + index
                val listedNumber = episodeNumber(page.title)
                if (listedNumber != null && listedNumber != number) return episodes
                val title = if (listedNumber != null) page.title else {
                    listOf(titlePrefix, "\u7B2C${number}\u96C6").filter(String::isNotBlank).joinToString(" ")
                }
                expanded += page.copy(
                    id = "bilibili:${bvid}:$number",
                    title = title,
                    vipRequired = group.vipRequired || page.vipRequired
                )
            }
        }
        val standalone = ranges.filter { it.second == null }.map { it.first }
        val result = (expanded + standalone).distinctBy { it.pageUrl }
        val resultNumbers = result.mapNotNull { episodeNumber(it.title) }
        val allOrdinalsPresent = resultNumbers.size == result.size && resultNumbers.distinct().size == expectedCount &&
            resultNumbers.toSet() == (1..expectedCount).toSet()
        return result.takeIf { it.size == expectedCount && allOrdinalsPresent } ?: episodes
    }

    private fun parseBilibiliEpisodeRange(title: String): BilibiliEpisodeRange? {
        val match = Regex("(?<!\\d)(\\d{1,3})\\s*[-\\uFF0D\\u2013\\u2014~\\uFF5E\\u81F3\\u5230]\\s*(\\d{1,3})(?:\\s*(?:\\u96C6|\\u671F|\\u8BDD|\\u8A71))?").find(title)
            ?: return null
        val first = match.groupValues[1].toIntOrNull() ?: return null
        val last = match.groupValues[2].toIntOrNull() ?: return null
        return BilibiliEpisodeRange(first, last).takeIf { first > 0 && last >= first && it.size <= 200 }
    }

    private fun fetchBilibiliEpisodeRangeView(bvid: String): JSONObject? = bilibiliViewRequestUrls(bvid, null)
        .asSequence()
        .mapNotNull { url -> runCatching { getJson(url, "https://www.bilibili.com/") }.getOrNull() }
        .firstOrNull { parseBilibiliEpisodes(it, bvid).isNotEmpty() }

    internal fun mergeBilibiliEpisodeLists(lists: List<List<NetworkEpisode>>): List<NetworkEpisode> {
        val unique = linkedMapOf<String, NetworkEpisode>()
        lists.forEach { episodes -> episodes.forEach { unique.putIfAbsent(it.pageUrl.substringBefore('#'), it) } }
        return unique.values.toList()
    }

    internal fun bilibiliViewRequestUrls(bvid: String?, aid: String?): List<String> = buildList {
        if (!bvid.isNullOrBlank()) add("https://api.bilibili.com/x/web-interface/view?bvid=${enc(bvid)}")
        if (!aid.isNullOrBlank()) {
            add("https://api.bilibili.com/x/web-interface/view?aid=${enc(aid)}")
            add("https://api.bilibili.com/x/web-interface/view/detail?aid=${enc(aid)}")
            add("https://app.bilibili.com/x/v2/view?aid=${enc(aid)}&mobi_app=android&build=1002000&platform=android")
        }
    }.distinct()

    internal fun parseBilibiliEpisodes(payload: JSONObject, bvidHint: String? = null): List<NetworkEpisode> {
        if (payload.optInt("code", -1) != 0) return emptyList()
        val data = payload.optJSONObject("data") ?: payload.optJSONObject("result") ?: return emptyList()
        val viewData = unwrapBilibiliViewData(data)
        val bvid = viewData.optString("bvid").ifBlank { bvidHint.orEmpty() }
        val pages = viewData.optJSONArray("pages")
        // Multi-part uploads own their `pages` array. Some also include a small
        // ugc_season section for recommendations; treating that section as the
        // video episode list truncates a 100-part upload to only a few rows.
        if (pages != null && pages.length() > 1 && bvid.isNotBlank()) {
            return parseBilibiliVideoPages(payload, bvid)
        }
        val seasonRows = bilibiliSeasonEpisodeRows(viewData)
        if (seasonRows.isNotEmpty()) {
            val seasonVip = isVipEpisode(data)
            return buildList {
                for ((index, row) in seasonRows.withIndex()) {
                    val epId = firstText(row, "id", "ep_id", "epid")
                    val arc = row.optJSONObject("arc")
                    val bvid = firstText(row, "bvid").ifBlank { firstText(arc, "bvid") }
                    val cid = firstText(row, "cid").ifBlank { firstText(arc, "cid") }
                    val aid = firstText(row, "aid").ifBlank { firstText(arc, "aid") }
                    val pageNo = row.optInt("page", 1).coerceAtLeast(1)
                    // A season episode id is the strongest per-episode identity.
                    // share_url often points to the season landing page, so using
                    // it first made every row open the same/default episode.
                    val url = when {
                        epId.isNotBlank() && bvid.matches(Regex("BV[0-9A-Za-z]+")) && cid.toLongOrNull() != null ->
                            "https://www.bilibili.com/bangumi/play/ep$epId?bvid=${enc(bvid)}&cid=${enc(cid)}"
                        epId.isNotBlank() -> "https://www.bilibili.com/bangumi/play/ep$epId"
                        bvid.isNotBlank() -> "https://www.bilibili.com/video/$bvid/?p=$pageNo"
                        aid.isNotBlank() -> "https://www.bilibili.com/video/av$aid/?p=$pageNo"
                        else -> https(firstText(row, "share_url", "url", "link"))
                    }
                    val title = clean(firstText(row, "long_title", "index_title", "title", "name", "share_copy")
                        .ifBlank { firstText(arc, "title") })
                    if (title.isBlank() || !url.startsWith("https://") || isBilibiliTransportChunkTitle(title)) continue
                    val id = epId.ifBlank { firstText(row, "cid", "aid").ifBlank { bvid.ifBlank { "$aid:$pageNo" } } }
                    add(NetworkEpisode("bilibili:$id", title.take(120), url, seasonVip || isVipEpisode(row)))
                }
            }.distinctBy { it.pageUrl }
        }
        val pageRows = pages ?: return emptyList()
        val videoVip = isVipEpisode(viewData) || (viewData.optJSONObject("rights")?.optInt("ugcPay", 0) ?: 0) > 0
        if (bvid.isBlank()) return emptyList()
        return buildList {
            for (index in 0 until pageRows.length()) {
                val page = pageRows.optJSONObject(index) ?: continue
                val number = page.optInt("page", index + 1)
                val title = page.optString("part").ifBlank { "P$number" }
                if (isBilibiliTransportChunkTitle(title)) continue
                add(NetworkEpisode("bilibili:$bvid:$number", title, "https://www.bilibili.com/video/$bvid/?p=$number", videoVip || isVipEpisode(page)))
            }
        }.distinctBy { it.pageUrl }
    }

    /** Read a UGC collection's own page list without merging recommendation sections. */
    internal fun parseBilibiliVideoPages(payload: JSONObject, bvidHint: String? = null): List<NetworkEpisode> {
        if (payload.optInt("code", -1) != 0) return emptyList()
        val data = payload.optJSONObject("data") ?: payload.optJSONObject("result") ?: return emptyList()
        val view = unwrapBilibiliViewData(data)
        val bvid = view.optString("bvid").ifBlank { bvidHint.orEmpty() }
        if (bvid.isBlank()) return emptyList()
        val pages = view.optJSONArray("pages") ?: return emptyList()
        val videoVip = isVipEpisode(view) || (view.optJSONObject("rights")?.optInt("ugcPay", 0) ?: 0) > 0
        return buildList {
            for (index in 0 until pages.length()) {
                val row = pages.optJSONObject(index) ?: continue
                val number = row.optInt("page", index + 1).coerceAtLeast(1)
                val title = clean(row.optString("part")).ifBlank { "P$number" }
                if (isBilibiliTransportChunkTitle(title)) continue
                add(NetworkEpisode("bilibili:$bvid:$number", title, "https://www.bilibili.com/video/$bvid/?p=$number", videoVip || isVipEpisode(row)))
            }
        }.distinctBy { it.pageUrl }
    }

    /** The Android view endpoint wraps the normal view payload under View/ViewInfo. */
    private fun unwrapBilibiliViewData(data: JSONObject): JSONObject {
        var current = data
        repeat(4) {
            if (current.optJSONArray("pages") != null || current.optJSONArray("episodes") != null || current.optJSONObject("ugc_season") != null) return current
            current = sequenceOf("View", "ViewInfo", "view", "archive")
                .mapNotNull(current::optJSONObject)
                .firstOrNull() ?: return current
        }
        return current
    }

    /** Prefer the selected season's official episode array; recommendation sections can contain other shows. */
    private fun bilibiliSeasonEpisodeRows(data: JSONObject): List<JSONObject> {
        val rows = linkedMapOf<String, JSONObject>()
        val seriesTitle = clean(firstText(data, "title", "tname"))
        val normalizedSeriesTitle = seriesTitle.filter(Char::isLetterOrDigit)
        fun addEpisodes(array: JSONArray?, enforceSeriesTitle: Boolean = false) {
            if (array == null) return
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                val arc = row.optJSONObject("arc")
                val id = firstText(row, "id", "ep_id", "epid", "bvid", "cid", "aid")
                    .ifBlank { firstText(arc, "bvid", "cid", "aid") }
                val title = firstText(row, "long_title", "index_title", "title", "name", "share_copy")
                    .ifBlank { firstText(arc, "title") }
                val archiveTitle = clean(firstText(arc, "title", "tname"))
                val normalizedArchiveTitle = archiveTitle.filter(Char::isLetterOrDigit)
                // Episode labels normally contain only an ordinal ("第1集"). Comparing
                // that label to the series name discarded valid rows and produced an
                // empty/partial season. Recommendations carry an archive title; filter
                // only those rows when that title clearly belongs to a different series.
                val sameSeries = !enforceSeriesTitle || normalizedSeriesTitle.isBlank() ||
                    normalizedArchiveTitle.isBlank() ||
                    normalizedArchiveTitle.contains(normalizedSeriesTitle) ||
                    normalizedSeriesTitle.contains(normalizedArchiveTitle)
                val url = firstText(row, "share_url", "url", "link")
                if (sameSeries && id.isNotBlank() && title.isNotBlank() && !isBilibiliNavigationTitle(title) &&
                    (url.isBlank() || url.startsWith("https://"))) rows.putIfAbsent(id, row)
            }
        }
        addEpisodes(data.optJSONArray("episodes"))
        val hasSeasonIdentity = firstText(data, "season_id", "seasonId", "media_id", "mediaId").isNotBlank()
        if (hasSeasonIdentity && rows.isNotEmpty()) return rows.values.toList()
        fun visitSections(value: Any?) {
            when (value) {
                is JSONArray -> for (index in 0 until value.length()) visitSections(value.opt(index))
                is JSONObject -> {
                    val sectionTitle = clean(firstText(value, "title", "name"))
                    val supplementarySection = sectionTitle.isNotBlank() &&
                        Regex("花絮|预告|預告|推荐|推薦|相关|相關|精彩|看点|看點|片段|特辑|特輯|专访|專訪|幕后|幕後|周边|周邊|盘点|盤點").containsMatchIn(sectionTitle)
                    if (!supplementarySection) {
                        addEpisodes(value.optJSONArray("episodes"), enforceSeriesTitle = true)
                        addEpisodes(value.optJSONArray("episode_list"), enforceSeriesTitle = true)
                        addEpisodes(value.optJSONArray("episodeList"), enforceSeriesTitle = true)
                        val keys = value.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            if (key.contains("section", true) || key.contains("module", true)) visitSections(value.opt(key))
                        }
                    }
                }
            }
        }
        listOf("section", "sections", "main_section", "sectionList").forEach { visitSections(data.opt(it)) }
        visitSections(data.opt("ugc_season"))
        return rows.values.toList()
    }

    /** Use Bilibili's public view and playurl APIs for an explicitly public, single-file part. */
    internal fun resolveBilibiliPublicMedia(episode: NetworkEpisode): String =
        resolveBilibiliPublicTracks(episode).videoUrl

    internal fun resolveBilibiliPublicTracks(episode: NetworkEpisode): PublicMediaTracks {
        val epId = Regex("/ep(\\d+)").find(episode.pageUrl)?.groupValues?.getOrNull(1)
        if (epId != null) {
            val season = bilibiliViewCache["ep:$epId"]
            val rows = (season?.optJSONObject("result") ?: season?.optJSONObject("data"))?.optJSONArray("episodes")
            val selected = rows?.let { values ->
                (0 until values.length()).asSequence().mapNotNull(values::optJSONObject)
                    .firstOrNull { it.optString("id") == epId }
            }
            val bvid = selected?.optString("bvid").orEmpty().ifBlank {
                Regex("[?&]bvid=([^&]+)").find(episode.pageUrl)?.groupValues?.getOrNull(1).orEmpty()
            }
            val cid = selected?.optLong("cid", 0L)?.takeIf { it > 0L }
                ?: Regex("[?&]cid=(\\d+)").find(episode.pageUrl)?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?: 0L
            if (bvid.isNotBlank() && cid > 0L) {
                val response = fetchBilibiliPlaybackPayload(
                    "episode-play-url",
                    bilibiliPublicPlayUrl(bvid, cid),
                    episode.pageUrl
                )
                return response?.let(::parseBilibiliPublicTracks) ?: PublicMediaTracks()
            }
            val response = fetchBilibiliPlaybackPayload("season-play-url", bilibiliPgcPublicPlayUrl(epId), episode.pageUrl)
            return response?.let(::parseBilibiliPublicTracks) ?: PublicMediaTracks()
        }
        val bvid = Regex("BV[0-9A-Za-z]+").find(episode.pageUrl)?.value ?: return PublicMediaTracks()
        val pageNumber = Regex("[?&]p=(\\d+)").find(episode.pageUrl)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        var view = bilibiliViewCache[bvid]
        var viewPages = view?.takeIf { it.optInt("code", -1) == 0 }
            ?.optJSONObject("data")?.optJSONArray("pages")
        var cid = bilibiliPageCid(viewPages, pageNumber)
        if (cid == null) {
            // Episode-list requests may cache a reduced season object without
            // the selected video's page array. Refresh with the canonical view API.
            view = fetchBilibiliPlaybackPayload(
                "canonical-view-page=$pageNumber",
                "https://api.bilibili.com/x/web-interface/view?bvid=${enc(bvid)}",
                episode.pageUrl
            )
            view?.takeIf { it.optInt("code", -1) == 0 }?.let { bilibiliViewCache[bvid] = it }
            viewPages = view?.takeIf { it.optInt("code", -1) == 0 }
                ?.optJSONObject("data")?.optJSONArray("pages")
            cid = bilibiliPageCid(viewPages, pageNumber)
        }
        if (cid == null) {
            cid = fetchBilibiliPlaybackPayload(
                "page-list-page=$pageNumber",
                "https://api.bilibili.com/x/player/pagelist?bvid=${enc(bvid)}",
                episode.pageUrl
            )?.takeIf { it.optInt("code", -1) == 0 }
                ?.optJSONArray("data")?.let { bilibiliPageCid(it, pageNumber) }
        }
        if (cid == null) {
            NetworkDiagnostics.warn(
                "NetworkBilibiliPlayback",
                "page cid unavailable page=$pageNumber cachedPages=${viewPages?.length() ?: 0}"
            )
            return PublicMediaTracks()
        }
        val selectedCid = cid
        // Bilibili returns CDN URLs that are rejected with HTTP 403 unless
        // the public HTML5 playback platform is requested explicitly.
        val play = fetchBilibiliPlaybackPayload(
            "play-url-page=$pageNumber",
            bilibiliPublicPlayUrl(bvid, selectedCid),
            episode.pageUrl
        ) ?: return PublicMediaTracks()
        val tracks = parseBilibiliPublicTracks(play)
        val data = play.optJSONObject("data") ?: play.optJSONObject("result")
        NetworkDiagnostics.info(
            "NetworkBilibiliPlayback",
            "page=$pageNumber code=${play.optInt("code", -1)} durl=${data?.optJSONArray("durl")?.length() ?: 0} " +
                "dashVideo=${data?.optJSONObject("dash")?.optJSONArray("video")?.length() ?: 0} " +
                "dashAudio=${data?.optJSONObject("dash")?.optJSONArray("audio")?.length() ?: 0} " +
                "resolved=${tracks.videoUrl.isNotBlank()}"
        )
        return tracks
    }

    private fun fetchBilibiliPlaybackPayload(stage: String, url: String, referer: String): JSONObject? =
        runCatching { getJson(url, referer) }
            .onSuccess { payload ->
                val data = payload.optJSONObject("data") ?: payload.optJSONObject("result")
                android.util.Log.i(
                    "NetworkBilibiliPlayback",
                    "$stage code=${payload.optInt("code", -1)} message=${payload.optString("message")} " +
                        "pages=${data?.optJSONArray("pages")?.length() ?: 0} " +
                        "durl=${data?.optJSONArray("durl")?.length() ?: 0} " +
                        "dashVideo=${data?.optJSONObject("dash")?.optJSONArray("video")?.length() ?: 0}"
                )
            }
            .onFailure { error ->
                android.util.Log.w(
                    "NetworkBilibiliPlayback",
                    "$stage failed: ${error.javaClass.simpleName}: ${error.message.orEmpty().take(160)}"
                )
            }
            .getOrNull()

    internal fun bilibiliPublicPlayUrl(bvid: String, cid: Long): String =
        "https://api.bilibili.com/x/player/playurl?bvid=${enc(bvid)}&cid=$cid&qn=16&fnval=16&fnver=0&fourk=0&platform=html5"

    internal fun bilibiliPgcPublicPlayUrl(epId: String): String =
        "https://api.bilibili.com/pgc/player/web/playurl?ep_id=${enc(epId)}&qn=16&fnval=16&fnver=0&fourk=0&platform=html5"

    internal fun bilibiliPageCid(pages: JSONArray?, pageNumber: Int): Long? =
        pages?.let { rows ->
            (0 until rows.length()).asSequence().mapNotNull(rows::optJSONObject)
                .firstOrNull { it.optInt("page") == pageNumber }
                ?.optLong("cid")?.takeIf { it > 0L }
        }

    internal fun parseBilibiliPublicMedia(payload: JSONObject): String {
        val tracks = parseBilibiliPublicTracks(payload)
        return tracks.videoUrl.takeIf { tracks.audioUrl.isBlank() }.orEmpty()
    }

    internal fun parseBilibiliPublicTracks(payload: JSONObject): PublicMediaTracks {
        if (payload.optInt("code", -1) != 0) return PublicMediaTracks()
        val data = payload.optJSONObject("data") ?: payload.optJSONObject("result") ?: return PublicMediaTracks()
        if (data.optInt("is_preview", 0) != 0) return PublicMediaTracks()
        val rows = data.optJSONArray("durl")
        if (rows?.length() == 1) {
            val url = rows.optJSONObject(0)?.optString("url").orEmpty()
            val publicUrl = url.takeIf {
                it.startsWith("https://") &&
                    listOf(".mp4", ".flv", ".m4s").any(it.substringBefore('?').lowercase()::endsWith)
            }.orEmpty()
            if (publicUrl.isNotBlank()) return PublicMediaTracks(videoUrl = publicUrl)
        }

        // A complete single durl is playable as a progressive source. Prefer it
        // to raw DASH representation URLs, which need their init/index ranges.
        val dash = data.optJSONObject("dash")
        val videos = dash?.optJSONArray("video")
        val audios = dash?.optJSONArray("audio")
        val videoUrl = videos?.optJSONObject(0)?.let { firstText(it, "baseUrl", "base_url") }.orEmpty()
        val audioUrl = audios?.optJSONObject(0)?.let { firstText(it, "baseUrl", "base_url") }.orEmpty()
        if (isBilibiliDashTrack(videoUrl) && isBilibiliDashTrack(audioUrl)) {
            return PublicMediaTracks(videoUrl, audioUrl)
        }
        if (rows == null) return PublicMediaTracks()
        // durl entries are byte ranges/segments. Do not hand only the first segment
        // to Media3 and present it as though it were the complete episode.
        if (rows.length() != 1) return PublicMediaTracks()
        return PublicMediaTracks()
    }

    internal fun isBilibiliDashTrack(url: String): Boolean = runCatching {
        val uri = java.net.URI(url)
        uri.scheme.equals("https", true) && uri.host.orEmpty().endsWith("bilivideo.com", true) &&
            uri.path.endsWith(".m4s", true)
    }.getOrDefault(false)
}
