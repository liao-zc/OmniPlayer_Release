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

/** Owns Tencent search transport, request body, pagination, episode and public-media rules. */
internal object NetworkSearchStrategy_Tencent {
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
        ): List<NetworkEpisode> = providerEpisodes + pageEpisodes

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

    internal fun parseTencent(json: JSONObject): List<NetworkVideo> {
        val itemList = json.optJSONObject("data")?.optJSONObject("normalList")?.optJSONArray("itemList") ?: return emptyList()
        return buildList {
            for (index in 0 until itemList.length()) {
                val item = itemList.optJSONObject(index) ?: continue
                val info = item.optJSONObject("videoInfo") ?: continue
                val subject = info.optJSONObject("subjectDoc")
                val title = clean(firstText(info, "title", "name").ifBlank { firstText(subject, "title", "name") })
                val count = subject?.optInt("videoNum") ?: info.optInt("videoNum")
                val poster = https(firstText(info, "cover", "image", "pic").ifBlank { firstText(info.optJSONObject("coverDoc"), "imgUrl", "cover") })
                val cardVip = NetworkAccessMetadata.hasExplicitVipFlag(info) ||
                    (subject != null && NetworkAccessMetadata.hasExplicitVipFlag(subject))
                val episodeGroups = listOfNotNull(
                    info.optJSONArray("episodeSites"),
                    subject?.optJSONArray("episodeSites"),
                    info.optJSONObject("coverDoc")?.optJSONArray("episodeSites"),
                    info.optJSONObject("episodeInfo")?.optJSONArray("episodeSites")
                )
                val episodes = buildList {
                    for (groups in episodeGroups) for (groupIndex in 0 until groups.length()) {
                        val group = groups.optJSONObject(groupIndex) ?: continue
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
                add(NetworkVideo(
                    "tencent:$id", title, target, poster, firstText(subject, "description", "desc"),
                    episodeCount = count.coerceAtLeast(episodes.size), siteId = "tencent",
                    episodes = episodes, episodeCollectionId = firstText(subject, "id", "coverId").ifBlank { id },
                    vipRequired = cardVip
                ))
            }
        }.distinctBy { it.url }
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
            val response = NetworkHttp.connect(endpoint)
                .method(org.jsoup.Connection.Method.POST)
                .userAgent(agent)
                .header("Referer", video.url)
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Content-Type", "application/json")
                .requestBody(request.toString())
                .ignoreContentType(true)
                .timeout(20_000)
                .execute()
                .body()
            val payload = JSONObject(response)
            NetworkDiagnostics.info("NetworkSearchTencent", "detail cid=$collectionId bytes=${response.length} shape=${tencentEpisodeShape(payload)}")
            parseTencentDetailEpisodes(payload, collectionId)
        }.onFailure { NetworkDiagnostics.warn("NetworkEpisodeTencent", "official detail lookup failed for $collectionId", it) }
            .getOrDefault(emptyList())

        // The detail API is identity scoped to the selected cid. Keep search rows
        // only as a fallback for official episode cards that the detail response omits.
        val merged = (detailEpisodes + video.episodes)
            .distinctBy { it.pageUrl.substringBefore('?') }
            .sortedWith(compareBy<NetworkEpisode> { episodeNumber(it.title) ?: Int.MAX_VALUE }.thenBy { it.title })
        NetworkDiagnostics.info(
            "NetworkEpisodeTencent",
            "collection=$collectionId detail=${detailEpisodes.size} preview=${video.episodes.size} merged=${merged.size} declared=${video.episodeCount}"
        )
        return merged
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
        return NetworkSiteSearchAdapters.PublicMediaResolution(mediaUrl = parseTencentPublicMedia(response))
    }

    internal fun tencentVideoId(pageUrl: String): String? {
        if (!pageUrl.startsWith("https://v.qq.com/")) return null
        return Regex("[?&](?:vid|videoId)=([A-Za-z0-9]{8,})", RegexOption.IGNORE_CASE)
            .find(pageUrl)?.groupValues?.getOrNull(1)
            ?: Regex("/([A-Za-z0-9]{8,})\\.html(?:[?#]|$)")
                .find(pageUrl)?.groupValues?.getOrNull(1)
    }

    internal fun parseTencentPublicMedia(response: String): String {
        val payload = tencentPayload(response) ?: return ""
        if (payload.optInt("code", 0) != 0 || payload.optInt("em", 0) != 0) return ""
        val video = payload.optJSONObject("vl")?.optJSONArray("vi")?.optJSONObject(0) ?: return ""
        val filename = video.optString("fn").takeIf { it.isNotBlank() && !it.contains("..") } ?: return ""
        val key = video.optString("fvkey").takeIf { it.isNotBlank() } ?: return ""
        // Tencent's public getinfo API still returns its CDN base as HTTP.
        // The same signed media URL is available over HTTPS; normalize before
        // composing it, otherwise the shared public-URL check discards it and
        // needlessly sends a playable result through the slower parser list.
        val base = https(video.optJSONObject("ul")?.optJSONArray("ui")?.optJSONObject(0)?.optString("url").orEmpty())
            .takeIf { it.isNotBlank() } ?: return ""
        val resolved = base.trimEnd('/') + "/" + filename + (if ('?' in base) "&" else "?") + "vkey=" + enc(key)
        return resolved.takeIf(::isPublicPlaybackUrl).orEmpty()
    }

    private fun tencentPayload(response: String): JSONObject? {
        val jsonText = response.trim().removePrefix("QZOutputJson=").trim().removeSuffix(";").trim()
        return runCatching { JSONObject(jsonText) }.getOrNull()
    }
}
