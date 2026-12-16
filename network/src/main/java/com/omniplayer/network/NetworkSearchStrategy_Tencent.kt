package com.omniplayer.network

import com.omniplayer.network.NetworkSiteSearchAdapters.clean
import com.omniplayer.network.NetworkSiteSearchAdapters.enc
import com.omniplayer.network.NetworkSiteSearchAdapters.episodeNumber
import com.omniplayer.network.NetworkSiteSearchAdapters.firstText
import com.omniplayer.network.NetworkSiteSearchAdapters.https
import com.omniplayer.network.NetworkSiteSearchAdapters.isPublicPlaybackUrl
import com.omniplayer.network.NetworkSiteSearchAdapters.isVipEpisode
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkVideo
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

/** Owns Tencent search transport, request body, pagination, episode and public-media rules. */
internal object NetworkSearchStrategy_Tencent {
    private const val MAX_TENCENT_TAB_PAGES = 8
    private const val MAX_TENCENT_TAB_EPISODES = 100

    /** Single source of truth for this site's public search, episode and public-media rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes,
        publicMedia = { episode, _ -> resolvePublicMedia(episode) }
    )

    /** This site's DOM rules; shared by HTML search and detail parsing. */
    internal val siteRules = NetworkSiteRules(
        searchCards = ".result_item, .list_item, .mod_result, .video_item, [class*=result-item], article",
        titleSelectors = ".result_title, .figure_title, [class*=title], h2, img[alt], a[title]",
        posterSelectors = ".figure img, .result_pic img, img[data-src], img[src]",
        detailTitleSelectors = ".video_title, .player-title, h1, [class*=title]",
        episodeSelectors = ".episode_list a[href], .mod_episode a[href], .playlist a[href], $NETWORK_COMMON_EPISODE_SELECTORS",
        mediaSelectors = "video[src], video source[src], .txp_video_container video[src], $NETWORK_COMMON_MEDIA_SELECTORS"
    )

    /** Tencent's search preview is partial, so its own detail pages supply the remaining episodes. */
    internal val detailPolicy = object : NetworkSiteDetailPolicy {
        override val crawlDetailPages: Boolean = true

        override fun assembleEpisodes(
            site: com.omniplayer.network.model.NetworkSite,
            video: NetworkVideo,
            providerEpisodes: List<NetworkEpisode>,
            pageEpisodes: List<NetworkEpisode>,
            nativeProvider: Boolean
        ): List<NetworkEpisode> = providerEpisodes.ifEmpty { pageEpisodes }

        override fun isSearchVideoPath(path: String): Boolean =
            path.startsWith("/x/cover/") || path.startsWith("/x/page/") || path.startsWith("/video/")

        override fun resolveProviderMedia(
            episode: NetworkEpisode,
            pageUrl: String,
            document: org.jsoup.nodes.Document
        ): NetworkSiteSearchAdapters.PublicMediaResolution = resolveTencentPublicMediaResult(episode)
    }

    private const val agent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup =
        NetworkSiteSearchAdapters.EpisodeLookup(fetchTencentEpisodes(video))

    fun resolvePublicMedia(episode: NetworkEpisode): String = resolveTencentPublicMedia(episode)

    internal fun searchBody(query: String, page: Int = 1): JSONObject =
        JSONObject().put("version", "26022601").put("clientType", 1).put("filterValue", "")
            .put("uuid", java.util.UUID.randomUUID().toString()).put("retry", 0).put("pagenum", page.coerceAtLeast(1) - 1)
            .put("pagesize", 30).put("queryFrom", 0).put("query", query).put("isneedQc", true)
            .put("featureList", org.json.JSONArray().put("DEFAULT_FEFEATURE").put("PC_SHORT_VIDEOS_WATERFALL")
                .put("PC_WANT_EPISODE_V2").put("PC_WANT_EPISODE").put("RECOMMEND_AI_QUERY"))

    fun searchPage(query: String, page: Int): NetworkSiteSearchAdapters.SearchPage {
        val connection = NetworkHttp.connect("https://pbaccess.video.qq.com/trpc.videosearch.mobile_search.MultiTerminalSearch/MbSearch?vversion_platform=2")
            .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
            .header("Referer", "https://v.qq.com/").header("Origin", "https://v.qq.com")
            .header("Content-Type", "application/json").ignoreContentType(true).timeout(20_000)
            .method(org.jsoup.Connection.Method.POST).requestBody(searchBody(query, page).toString()).execute()
        val payload = JSONObject(connection.body())
        val rows = payload.optJSONObject("data")?.optJSONObject("normalList")?.optJSONArray("itemList")?.length() ?: 0
        return NetworkSiteSearchAdapters.SearchPage(
            parseTencent(payload),
            NetworkSiteSearchAdapters.hasNextSearchPage(payload, page, rows, 30)
        )
    }

    /** Tencent's empty-query search endpoint returns the site's current recommendation feed. */
    fun recommendationPage(page: Int = 1): NetworkSiteSearchAdapters.SearchPage = searchPage("", page)

    internal fun parseTencent(json: JSONObject): List<NetworkVideo> {
        val data = json.optJSONObject("data") ?: return emptyList()
        // Tencent puts the official series card in areaBoxList (often MainNeed),
        // while normalList contains individual clips from that series. Parse the
        // official collection first so it is selectable ahead of clip fallbacks.
        val itemLists = buildList<Pair<JSONArray, Boolean>> {
            val areaBoxes = data.optJSONArray("areaBoxList")
            if (areaBoxes != null) {
                for (index in 0 until areaBoxes.length()) {
                    areaBoxes.optJSONObject(index)?.optJSONArray("itemList")?.let { add(it to true) }
                }
            }
            data.optJSONObject("normalList")?.optJSONArray("itemList")?.let { add(it to false) }
        }
        if (itemLists.isEmpty()) return emptyList()
        return buildList {
            for ((itemList, officialBlock) in itemLists) for (index in 0 until itemList.length()) {
                val item = itemList.optJSONObject(index) ?: continue
                val info = item.optJSONObject("videoInfo") ?: continue
                val subject = info.optJSONObject("subjectDoc")
                // A clip can point at the same subject as the series. Preserve its
                // own title and keep it out of that series collection.
                val itemTitle = clean(firstText(info, "title", "name"))
                val seriesTitle = clean(firstText(subject, "title", "name"))
                val supplementary = NetworkSearchResultPolicy.isSupplementaryResult(item, itemTitle)
                val title = if (supplementary) itemTitle else seriesTitle.ifBlank { itemTitle }
                val count = if (supplementary) 0 else subject?.optInt("videoNum", 0)?.takeIf { it > 0 }
                    ?: info.optInt("videoNum", 0).takeIf { it > 0 }
                val poster = https(firstText(info, "cover", "image", "pic").ifBlank { firstText(info.optJSONObject("coverDoc"), "imgUrl", "cover") })
                val cardVip = NetworkAccessMetadata.hasExplicitVipFlag(info) ||
                    (subject != null && NetworkAccessMetadata.hasExplicitVipFlag(subject))
                val episodeGroups = if (supplementary) emptyList() else listOfNotNull(
                    info.opt("episodeSites"),
                    subject?.opt("episodeSites"),
                    info.optJSONObject("coverDoc")?.opt("episodeSites"),
                    info.optJSONObject("episodeInfo")?.opt("episodeSites")
                ).flatMap(::tencentEpisodeGroups)
                val episodes = buildList {
                    for (group in episodeGroups) {
                        val list = group.optJSONArray("episodeInfoList") ?: group.optJSONArray("episodes") ?: continue
                        for (episodeIndex in 0 until list.length()) {
                            val episode = list.optJSONObject(episodeIndex) ?: continue
                            val episodeUrl = https(episode.optString("url").ifBlank { episode.optString("link") })
                            if (episodeUrl.startsWith("https://")) {
                                val accessClassified = NetworkAccessMetadata.hasAccessClassification(episode)
                                val episodeVip = NetworkAccessMetadata.hasExplicitVipFlag(episode) ||
                                    (!accessClassified && (cardVip || isVipEpisode(episode)))
                                add(NetworkEpisode(
                                    "tencent:${episode.optString("id")}",
                                    episode.optString("title").ifBlank { episode.optString("name") },
                                    episodeUrl,
                                    episodeVip,
                                    accessClassified
                                ))
                            }
                        }
                    }
                }.distinctBy { it.pageUrl }
                val firstEpisode = episodes.firstOrNull()
                val id = firstText(info, "id", "vid", "videoId")
                    .ifBlank { firstText(item.optJSONObject("doc"), "id", "coverId") }
                    .ifBlank { firstText(subject, "id", "coverId") }
                    .ifBlank { firstEpisode?.id?.removePrefix("tencent:").orEmpty() }
                if (title.isBlank() || id.isBlank()) continue
                val target = firstText(info, "url", "link", "vUrl").let(::https)
                    .ifBlank { firstEpisode?.pageUrl.orEmpty() }
                    .ifBlank { "https://v.qq.com/x/cover/$id.html" }
                val sortMetadata = NetworkSearchResultPolicy.metadata(item)
                add(NetworkVideo(
                    "tencent:$id", title, target, poster, firstText(subject, "description", "desc"),
                    episodeCount = count ?: 0, siteId = "tencent",
                    episodes = episodes,
                    episodeCollectionId = if (supplementary) "" else firstText(subject, "id", "coverId").ifBlank { id },
                    vipRequired = cardVip,
                    publishedAtMs = sortMetadata.publishedAtMs,
                    sizeBytes = sortMetadata.sizeBytes,
                    durationSeconds = NetworkSearchResultPolicy.parseDurationSeconds(
                        info.optJSONObject("videoDoc")?.opt("timeLong")
                    ),
                    isOfficialCollection = officialBlock && !supplementary,
                    isSupplementary = supplementary
                ))
            }
        }.distinctBy { it.url }
    }

    /** Tencent returns episodeSites as either a list or one object holding all episodes. */
    internal fun tencentEpisodeGroups(value: Any?): List<JSONObject> = when (value) {
        is JSONArray -> buildList {
            for (index in 0 until value.length()) {
                val group = value.optJSONObject(index) ?: continue
                if (group.has("episodeInfoList") || group.has("episodes")) add(group)
                else addAll(tencentEpisodeGroups(group))
            }
        }
        is JSONObject -> if (value.has("episodeInfoList") || value.has("episodes")) {
            listOf(value)
        } else {
            buildList {
                val keys = value.keys()
                while (keys.hasNext()) addAll(tencentEpisodeGroups(value.opt(keys.next())))
            }
        }
        else -> emptyList()
    }

    /** Load the selected Tencent series' public detail cards, which expose more than search previews. */
    internal fun fetchTencentEpisodes(video: NetworkVideo): List<NetworkEpisode> {
        val collectionId = video.episodeCollectionId.ifBlank {
            Regex("/x/cover/([^/?#]+)").find(video.url)?.groupValues?.getOrNull(1).orEmpty()
        }
        if (collectionId.isBlank()) return video.episodes.distinctBy { it.pageUrl.substringBefore('?') }

        val endpoint = "https://pbaccess.video.qq.com/trpc.vector_layout.page_view.PageService/getPage" +
            "?video_appid=3000010&vversion_platform=2&vversion_name=8.5.96&vdevice_guid=omniplayer-public"
        val request = JSONObject()
            .put("page_params", JSONObject()
                .put("cid", collectionId)
                .put("req_from", "web_vsite")
                .put("new_mark_label_enabled", "1"))
            .put("page_bypass_params", JSONObject()
                .put("params", JSONObject().put("caller_id", "3000010").put("platform_id", "2"))
                .put("scene", "desk_detail")
                .put("app_version", "")
                .put("abtest_bypass_id", ""))
            .put("page_context", JSONObject())

        val detailEpisodes = runCatching {
            val firstPage = fetchTencentDetailPage(endpoint, request, video.url)
                ?: return@runCatching emptyList()
            val pageParams = tencentEpisodeTabPageParams(firstPage, collectionId)
            val hasSelectedCollectionPage = pageParams.any {
                it.optString("req_from_second_type") == "detail_operation"
            }
            val pages = if (pageParams.isEmpty()) {
                listOf(firstPage)
            } else {
                buildList {
                    if (!hasSelectedCollectionPage) add(firstPage)
                    addAll(pageParams.mapNotNull { page ->
                        fetchTencentDetailPage(endpoint, request.put("page_params", page), video.url)
                    })
                }
            }
            pages.flatMap { parseTencentDetailEpisodes(it, collectionId) }
                .distinctBy { it.pageUrl.substringBefore('?') }
        }.onFailure { NetworkDiagnostics.warn("NetworkEpisodeTencent", "official detail lookup failed for $collectionId", it) }
            .getOrDefault(emptyList())

        // Search previews can mix bonus clips and only part of the current season.
        // Once the selected collection's detail API returns rows, use those rows
        // alone; use search episodes only when the official detail call is empty.
        val selectedEpisodes = selectTencentEpisodeSource(detailEpisodes, video.episodes)
        NetworkDiagnostics.info(
            "NetworkEpisodeTencent",
            "collection=$collectionId detail=${detailEpisodes.size} preview=${video.episodes.size} selected=${selectedEpisodes.size} source=${if (detailEpisodes.isNotEmpty()) "detail" else "preview"} declared=${video.episodeCount}"
        )
        return selectedEpisodes
    }

    internal fun selectTencentEpisodeSource(
        detailEpisodes: List<NetworkEpisode>,
        searchPreviewEpisodes: List<NetworkEpisode>
    ): List<NetworkEpisode> = (detailEpisodes.ifEmpty { searchPreviewEpisodes })
        .distinctBy { it.pageUrl.substringBefore('?') }
        .sortedWith(compareBy<NetworkEpisode> { episodeNumber(it.title) ?: Int.MAX_VALUE }.thenBy { it.title })

    private fun fetchTencentDetailPage(
        endpoint: String,
        request: JSONObject,
        referer: String
    ): JSONObject? = runCatching {
        val response = NetworkHttp.connect(endpoint)
            .method(org.jsoup.Connection.Method.POST)
            .userAgent(agent)
            .header("Referer", referer)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Content-Type", "application/json")
            .requestBody(request.toString())
            .ignoreContentType(true)
            .timeout(20_000)
            .execute()
            .body()
        val payload = JSONObject(response)
        NetworkDiagnostics.info("NetworkSearchTencent", "detail bytes=${response.length} shape=${tencentEpisodeShape(payload)}")
        payload.takeIf { it.optInt("ret", 0) == 0 }
    }.onFailure { NetworkDiagnostics.warn("NetworkEpisodeTencent", "official detail page request failed", it) }
        .getOrNull()

    internal fun tencentEpisodeTabPageParams(payload: JSONObject, expectedCollectionId: String): List<JSONObject> {
        val pages = linkedMapOf<String, JSONObject>()

        fun parsePageContext(raw: String): JSONObject? {
            val params = JSONObject()
            raw.split('&').forEach { pair ->
                val separator = pair.indexOf('=')
                val key = if (separator < 0) pair else pair.substring(0, separator)
                val value = if (separator < 0) "" else pair.substring(separator + 1)
                val decodedKey = runCatching { URLDecoder.decode(key, Charsets.UTF_8.name()) }.getOrNull()
                    ?.takeIf(String::isNotBlank) ?: return@forEach
                val decodedValue = runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault("")
                params.put(decodedKey, decodedValue)
            }
            val begin = params.optInt("episode_begin", 0)
            val end = params.optInt("episode_end", 0)
            val chapterName = params.optString("chapter_name").trim()
            val mainChapter = chapterName.isBlank() || Regex("^(?:正片|正片完整版|完整版)$").matches(chapterName)
            val supplementaryChapter = chapterName.isNotBlank() && !mainChapter
            val pagedEpisodeRange = begin > 1 && end >= begin && end - begin < MAX_TENCENT_TAB_EPISODES && !supplementaryChapter
            val selectedCollectionTab = params.optString("cid") == expectedCollectionId &&
                params.optString("req_from") == "web_vsite" &&
                params.optString("req_from_second_type") == "detail_operation" &&
                mainChapter
            return params.takeIf { params.optString("cid") == expectedCollectionId && (pagedEpisodeRange || selectedCollectionTab) }
        }

        fun visit(value: Any?) {
            when (value) {
                is JSONArray -> for (index in 0 until value.length()) visit(value.opt(index))
                is JSONObject -> {
                    val params = value.optJSONObject("params")
                    val rawPageContext = params?.optString("page_context").orEmpty()
                    if (rawPageContext.isNotBlank()) {
                        parsePageContext(rawPageContext)?.let { pageParams ->
                            val key = "${pageParams.optString("cid")}:${pageParams.optInt("episode_begin")}:${pageParams.optInt("episode_end")}:${pageParams.optString("chapter_name")}"
                            pages.putIfAbsent(key, pageParams)
                        }
                    }
                    if (value.optString("type") == "pc_web_episode_list" && params != null) {
                        val tabs = runCatching { JSONArray(params.optString("tabs")) }.getOrNull()
                        if (tabs != null) {
                            for (index in 0 until tabs.length()) {
                                val tab = tabs.optJSONObject(index) ?: continue
                                val pageParams = parsePageContext(tab.optString("page_context")) ?: continue
                                val key = "${pageParams.optString("cid")}:${pageParams.optInt("episode_begin")}:${pageParams.optInt("episode_end")}:${pageParams.optString("chapter_name")}"
                                pages.putIfAbsent(key, pageParams)
                            }
                        }
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) visit(value.opt(keys.next()))
                }
            }
        }

        visit(payload.optJSONObject("data")?.opt("CardList"))
        return pages.values.sortedBy { it.optInt("episode_begin") }.take(MAX_TENCENT_TAB_PAGES)
    }

    private fun tencentEpisodeShape(payload: JSONObject): String {
        val pageSizes = mutableListOf<Int>()
        var episodeLists = 0
        fun visit(value: Any?) {
            when (value) {
                is JSONArray -> {
                    pageSizes += value.length()
                    for (index in 0 until value.length()) visit(value.opt(index))
                }
                is JSONObject -> {
                    if (value.optString("type") == "pc_web_episode_list") {
                        episodeLists++
                        val params = value.optJSONObject("params")
                        params?.optJSONArray("episodeInfoList")?.let { pageSizes += it.length() }
                        params?.optJSONArray("episodes")?.let { pageSizes += it.length() }
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) visit(value.opt(keys.next()))
                }
            }
        }
        visit(payload.optJSONObject("data")?.opt("CardList"))
        return "episodeCards=$episodeLists arraySizes=${pageSizes.distinct().sorted().takeLast(12)}"
    }

    internal fun parseTencentDetailEpisodes(payload: JSONObject, expectedCollectionId: String): List<NetworkEpisode> {
        if (payload.optInt("ret", 0) != 0) return emptyList()
        val root = payload.optJSONObject("data") ?: return emptyList()
        val output = linkedMapOf<String, NetworkEpisode>()

        fun visit(value: Any?) {
            when (value) {
                is JSONArray -> for (index in 0 until value.length()) visit(value.opt(index))
                is JSONObject -> {
                    val params = value.optJSONObject("params")
                    if (value.optString("type") == "pc_web_episode_list" && params != null) {
                        val cid = params.optString("cid")
                        val vid = params.optString("vid")
                        val title = clean(params.optString("play_title").ifBlank { params.optString("title") })
                        if (cid == expectedCollectionId && vid.matches(Regex("[A-Za-z0-9]{6,}")) && title.isNotBlank()) {
                            val url = "https://v.qq.com/x/cover/$cid/$vid.html"
                            output.putIfAbsent(url, NetworkEpisode("tencent:$cid:$vid", title.take(120), url, isVipEpisode(params), NetworkAccessMetadata.hasAccessClassification(params)))
                        }
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) visit(value.opt(keys.next()))
                }
            }
        }
        visit(root.opt("CardList"))
        return output.values.toList()
    }

    /** Request the provider's play metadata for the selected episode. */
    internal fun resolveTencentPublicMedia(episode: NetworkEpisode): String =
        resolveTencentPublicMediaResult(episode).mediaUrl

    internal fun resolveTencentPublicMediaResult(episode: NetworkEpisode): NetworkSiteSearchAdapters.PublicMediaResolution {
        val videoId = tencentVideoId(episode.pageUrl) ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        if (!episode.pageUrl.startsWith("https://v.qq.com/")) return NetworkSiteSearchAdapters.PublicMediaResolution()
        val response = runCatching {
            NetworkHttp.connect("https://vv.video.qq.com/getinfo?vids=${enc(videoId)}&platform=101001&charge=0&otype=json&defn=shd")
                .userAgent(agent).header("Referer", episode.pageUrl).timeout(12_000)
                .ignoreContentType(true).execute().body()
        }.getOrNull() ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        return parseTencentPublicMediaResolution(response)
    }

    internal fun tencentVideoId(pageUrl: String): String? {
        if (!pageUrl.startsWith("https://v.qq.com/")) return null
        return Regex("[?&](?:vid|videoId)=([A-Za-z0-9]{8,})", RegexOption.IGNORE_CASE)
            .find(pageUrl)?.groupValues?.getOrNull(1)
            ?: Regex("/([A-Za-z0-9]{8,})\\.html(?:[?#]|$)")
                .find(pageUrl)?.groupValues?.getOrNull(1)
    }

    internal fun parseTencentPublicMedia(response: String): String =
        parseTencentPublicMediaResolution(response).mediaUrl

    internal fun parseTencentPublicMediaResolution(response: String): NetworkSiteSearchAdapters.PublicMediaResolution {
        val payload = tencentPayload(response) ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        if (payload.optInt("code", 0) != 0 || payload.optInt("em", 0) != 0) return NetworkSiteSearchAdapters.PublicMediaResolution()
        val video = payload.optJSONObject("vl")?.optJSONArray("vi")?.optJSONObject(0)
            ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        val filename = video.optString("fn").takeIf { it.isNotBlank() && !it.contains("..") }
            ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        val key = video.optString("fvkey").takeIf { it.isNotBlank() }
            ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        // Tencent's public getinfo API still returns its CDN base as HTTP.
        // The same signed media URL is available over HTTPS; normalize before
        // composing it, otherwise the shared public-URL check discards it and
        // needlessly sends a playable result through the slower parser list.
        val bases = video.optJSONObject("ul")?.optJSONArray("ui")?.let { urls ->
            (0 until urls.length()).mapNotNull { index ->
                val value = https(urls.optJSONObject(index)?.optString("url").orEmpty())
                value.takeIf { candidate ->
                    runCatching {
                        val host = java.net.URI(candidate).host.orEmpty()
                        host.contains('.') && host.any(Char::isLetter)
                    }.getOrDefault(false)
                }
            }
        }.orEmpty()
        // Tencent may list raw IPv4 CDN addresses before its DNS alias. HTTPS
        // certificates match the alias, so prefer a hostname instead of turning
        // a certificate identity failure into a playback failure.
        val base = bases.firstOrNull() ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        val originalHost = runCatching { java.net.URI(base).host }.getOrNull()
            ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        val tlsHost = if (originalHost.endsWith(".dispatch.tc.qq.com")) {
            originalHost.removeSuffix("dispatch.tc.qq.com") + "music.tc.qq.com"
        } else originalHost
        val requestHost = if (tlsHost == originalHost) emptyMap() else mapOf("Host" to originalHost)
        val authorityStart = base.indexOf("://") + 3
        val authorityEnd = base.indexOfAny(charArrayOf('/', '?', '#'), authorityStart)
            .takeIf { it >= 0 } ?: base.length
        val tlsBase = base.substring(0, authorityStart) + tlsHost + base.substring(authorityEnd)
        val resolved = tlsBase.trimEnd('/') + "/" + filename + (if ('?' in tlsBase) "&" else "?") + "vkey=" + enc(key)
        return if (isPublicPlaybackUrl(resolved)) {
            NetworkSiteSearchAdapters.PublicMediaResolution(mediaUrl = resolved, headers = requestHost)
        } else NetworkSiteSearchAdapters.PublicMediaResolution()
    }

    private fun tencentPayload(response: String): JSONObject? {
        val jsonText = response.trim().removePrefix("QZOutputJson=").trim().removeSuffix(";").trim()
        return runCatching { JSONObject(jsonText) }.getOrNull()
    }
}
