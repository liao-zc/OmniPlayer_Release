package com.omniplayer.network

import com.omniplayer.network.NetworkSiteSearchAdapters.clean
import com.omniplayer.network.NetworkSiteSearchAdapters.enc
import com.omniplayer.network.NetworkSiteSearchAdapters.firstText
import com.omniplayer.network.NetworkSiteSearchAdapters.https
import com.omniplayer.network.NetworkSiteSearchAdapters.isVipEpisode
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkVideo
import org.json.JSONArray
import org.json.JSONObject

/** Owns Mango search API, same-site HTML fallback, pagination and episode rules. */
internal object NetworkSearchStrategy_Mango {
    /** Single source of truth for this site's public search and episode rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes
    )

    /** This site's DOM rules; shared by HTML search and detail parsing. */
    internal val siteRules = NetworkSiteRules(
        searchCards = ".m-search-card, .m-search-list li, .search-list li, [class*=video-card], article",
        titleSelectors = ".card-title, .title, [class*=title], h2, img[alt], a[title]",
        posterSelectors = ".card-pic img, .m-search-card img, img[data-src], img[src]",
        detailTitleSelectors = ".m-video-info h1, .video-title, h1, [class*=title]",
        episodeSelectors = ".episode-list a[href], .episode-box a[href], .m-video-series a[href], $NETWORK_COMMON_EPISODE_SELECTORS",
        mediaSelectors = "video[src], video source[src], .mgtv-player video[src], $NETWORK_COMMON_MEDIA_SELECTORS"
    )

    /** Mango detail HTML contains season tabs and recommendations; clipId scopes its own series. */
    internal val detailPolicy = object : NetworkSiteDetailPolicy {
        override fun filterEpisodes(video: NetworkVideo, episodes: List<NetworkEpisode>): List<NetworkEpisode> {
            if (video.episodeCollectionId.isBlank() || episodes.isEmpty()) return episodes
            val matched = episodes.filter { episode ->
                val episodeCollection = Regex("mgtv\\.com/b/(\\d+)/").find(episode.pageUrl)?.groupValues?.getOrNull(1)
                episodeCollection == null || episodeCollection == video.episodeCollectionId
            }
            // A supplementary clip can be the search hit; keep the page's own
            // main-series rows instead of dropping the whole batch when none match.
            return matched.ifEmpty { episodes }
        }

        override fun isSearchVideoPath(path: String): Boolean =
            Regex("/b/\\d+/\\d+").containsMatchIn(path)

        override fun isSiteEpisodeJson(value: JSONObject, expectedCollectionId: String): Boolean =
            mangoEpisode(value, expectedCollectionId)

        override fun episodeTargetOverride(
            value: JSONObject,
            pageUrl: String,
            expectedCollectionId: String,
            currentTarget: String,
            isEpisode: Boolean
        ): String? = if (mangoEpisode(value, expectedCollectionId)) {
            "https://www.mgtv.com/b/${value.optString("clipId")}/${value.optString("partId")}.html"
        } else null
    }

    private fun mangoEpisode(value: JSONObject, expectedCollectionId: String): Boolean =
        value.optString("partId").isNotBlank() && value.optString("clipId").isNotBlank() &&
            (expectedCollectionId.isBlank() || value.optString("clipId") == expectedCollectionId)

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup =
        NetworkSiteSearchAdapters.EpisodeLookup(fetchMangoEpisodes(video))

    internal fun searchApiUrl(query: String, page: Int = 1): String =
        "https://mobileso.bz.mgtv.com/pc/search/v1?q=${NetworkSiteSearchAdapters.encodeQuery(query)}&pn=${page.coerceAtLeast(1)}&pc=10&uid=&corr=0"

    fun searchPage(query: String, page: Int): NetworkSiteSearchAdapters.SearchPage {
        val searchPageUrl = "https://so.mgtv.com/so?k=${NetworkSiteSearchAdapters.encodeQuery(query)}&page=${page.coerceAtLeast(1)}"
        val payload = runCatching { NetworkSiteSearchAdapters.getJson(searchApiUrl(query, page), searchPageUrl) }
            .onFailure { NetworkDiagnostics.warn("NetworkSearchMango", "public search API unavailable; trying the official search page", it) }
            .getOrNull()
        val apiResults = payload?.let(::parseMango).orEmpty()
            .let { NetworkSiteSearchAdapters.selectProviderSearchResults("mango", it) }
        if (apiResults.isNotEmpty()) {
            val count = payload?.optJSONObject("data")?.optJSONArray("contents")?.let { contents ->
                (0 until contents.length()).sumOf { index ->
                    val block = contents.optJSONObject(index)
                    block?.optJSONArray("data")?.length() ?: block?.optJSONArray("list")?.length() ?: 0
                }
            } ?: 0
            return NetworkSiteSearchAdapters.SearchPage(
                apiResults,
                payload?.let { NetworkSiteSearchAdapters.hasNextSearchPage(it, page, count, 10) } ?: false
            )
        }

        val site = NetworkSites.defaults.first { it.id == "mango" }
        val document = runCatching {
            NetworkHttp.connect(searchPageUrl)
                .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
                .header("Referer", "https://www.mgtv.com/")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .timeout(20_000).followRedirects(true).get()
        }.onFailure { NetworkDiagnostics.warn("NetworkSearchMango", "official HTML search fallback failed", it) }
            .getOrNull() ?: return NetworkSiteSearchAdapters.SearchPage()
        val results = NetworkSiteSearchAdapters.selectProviderSearchResults(
            "mango", NetworkCatalog.parse(site, searchPageUrl, document)
        )
        val hasNext = NetworkCatalog.nextPageUrl(document).isNotBlank() || results.size >= 10
        return NetworkSiteSearchAdapters.SearchPage(results, hasNext)
    }

    internal fun parseMango(json: JSONObject): List<NetworkVideo> {
        val data = json.optJSONObject("data") ?: return emptyList()
        val contents = data.optJSONArray("contents")
        val listItems = data.optJSONArray("listItems")
        if ((contents == null || contents.length() == 0) && (listItems == null || listItems.length() == 0)) {
            return emptyList()
        }
        val output = linkedMapOf<String, NetworkVideo>()
        val items = flattenSearchItems(buildList {
            listItems?.let(::add)
            contents?.let(::add)
        })
        for (item in items) {
            val title = cleanSearchTitle(firstText(item, "title", "name", "videoName", "t1"))
            val target = https(firstText(item, "url", "href", "link", "pc", "playUrl"))
            if (title.isBlank() || !target.startsWith("https://")) continue
            val id = firstText(item, "vid", "id", "videoId", "cid").ifBlank { target.substringAfterLast('/') }
            val playbackSiteId = siteIdFor(target)
            val collectionId = when (playbackSiteId) {
                "tencent" -> Regex("/x/cover/([^/?#]+)").find(target)?.groupValues?.getOrNull(1)
                    ?.removeSuffix(".html").orEmpty()
                "iqiyi" -> firstText(item, "qipu_id", "qipuId", "albumId", "album_id")
                "youku" -> Regex("youku\\.com/(?:show_page/id_|v_show/id_)([^/?#]+)")
                    .find(target)?.groupValues?.getOrNull(1).orEmpty()
                else -> Regex("mgtv\\.com/b/(\\d+)").find(target)?.groupValues?.getOrNull(1).orEmpty()
            }
            val sortMetadata = NetworkSearchResultPolicy.metadata(item)
            val supplementary = NetworkSearchResultPolicy.isSupplementaryResult(item, title)
            output.putIfAbsent(target, NetworkVideo(
                "${siteIdFor(target)}:$id", title, target,
                https(firstText(item, "img", "image", "cover", "pic")),
                firstText(item, "desc", "description"),
                episodeCount = if (supplementary) 0 else item.optInt("videoCount", item.optInt("episodeCount")),
                siteId = playbackSiteId, searchSiteId = "mango",
                episodeCollectionId = if (supplementary) "" else collectionId,
                vipRequired = NetworkAccessMetadata.hasExplicitVipFlag(item),
                publishedAtMs = sortMetadata.publishedAtMs,
                sizeBytes = sortMetadata.sizeBytes,
                durationSeconds = NetworkSearchResultPolicy.parseDurationSeconds(item.opt("duration")),
                isOfficialCollection = !supplementary &&
                    item.optInt("videoCount", item.optInt("episodeCount")) >= 2,
                isSupplementary = supplementary
            ))
        }
        return output.values.toList()
    }

    private fun flattenSearchItems(blocks: List<JSONArray>): List<JSONObject> = buildList {
        blocks.forEach { block ->
            for (index in 0 until block.length()) {
                val item = block.optJSONObject(index) ?: continue
                val nested = item.optJSONArray("data") ?: item.optJSONArray("list")
                if (nested == null) add(item)
                else for (nestedIndex in 0 until nested.length()) {
                    nested.optJSONObject(nestedIndex)?.let(::add)
                }
            }
        }
    }

    /** Reads the public episode list used by the official Mango detail page. */
    internal fun fetchMangoEpisodes(video: NetworkVideo): List<NetworkEpisode> {
        // Mango search also returns related-clip collections for standalone videos.
        // For season cards, the official list endpoint is more reliable than the
        // search count, which is often absent. Keep one-off specials out of that path.
        if (video.episodeCount <= 0 && !isSeasonCollectionCandidate(video.title)) return emptyList()
        val requestIds = mangoEpisodeRequestIds(video.url, video.episodeCollectionId) ?: return emptyList()
        val (collectionId, currentVideoId) = requestIds
        val found = linkedMapOf<String, NetworkEpisode>()
        for (page in 1..10) {
            val url = "https://mobile.api.mgtv.com/vod/video/positives?clipId=${enc(collectionId)}&mainClipId=${enc(collectionId)}&videoId=${enc(currentVideoId)}&page=$page&pageNum=$page&pageSize=60&t_mainClipId=${enc(collectionId)}&t_mainDisplayType=2&t_positiveVodRework=1&t_relClipIds=&t_seriesClipIds=${enc(collectionId)}&t_userIsVip=unknown&t_videoId=${enc(currentVideoId)}&vodAbStrategy=1"
            val payload = runCatching { NetworkSiteSearchAdapters.getJson(url, video.url) }.getOrNull() ?: break
            if (payload.optInt("code", -1) != 0) break
            val parsed = parseMangoEpisodeList(payload, collectionId)
            parsed.forEach { found.putIfAbsent(it.pageUrl, it) }
            val data = payload.optJSONObject("data") ?: break
            val rows = data.optJSONArray("list") ?: break
            val paging = data.optJSONObject("page")
            if (rows.length() == 0 || page >= (paging?.optInt("pageTotal", 1) ?: 1) || rows.length() < 60) break
        }
        return found.values.toList()
    }

    internal fun isSeasonCollectionCandidate(title: String): Boolean {
        val namesSeason = Regex("第[一二三四五六七八九十0-9]+季|20\\d{2}").containsMatchIn(title)
        val namesOneOff = Regex("巅峰会|巔峰會|精华版|精華版|半决赛|半決賽|花絮|精彩片段|预告|預告")
            .containsMatchIn(title)
        return namesSeason && !namesOneOff
    }

    internal fun mangoEpisodeRequestIds(pageUrl: String, declaredCollectionId: String): Pair<String, String>? {
        val match = Regex("mgtv\\.com/b/(\\d+)(?:/(\\d+))?").find(pageUrl) ?: return null
        val collectionId = declaredCollectionId.ifBlank { match.groupValues[1] }
        if (collectionId.isBlank()) return null
        return collectionId to match.groupValues[2].ifBlank { collectionId }
    }

    internal fun parseMangoEpisodeList(payload: JSONObject, collectionId: String): List<NetworkEpisode> {
        val data = payload.optJSONObject("data") ?: return emptyList()
        if (!mangoResponseContainsSeasonTab(data, collectionId)) return emptyList()
        val rows = data.optJSONArray("list") ?: return emptyList()
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                if (row.optString("clipId").ifBlank { collectionId } != collectionId) continue
                val episodeId = row.optString("videoId").ifBlank { row.optString("id") }
                val title = clean(row.optJSONObject("detailTitle")?.optString("title").orEmpty())
                    .ifBlank { clean(row.optString("title")) }
                if (episodeId.isBlank() || title.isBlank()) continue
                val target = "https://www.mgtv.com/b/$collectionId/$episodeId.html"
                add(NetworkEpisode("mango:$collectionId:$episodeId", title, target, isVipEpisode(row), NetworkAccessMetadata.hasAccessClassification(row)))
            }
        }.distinctBy { it.pageUrl }
    }

    internal fun mangoResponseContainsSeasonTab(data: JSONObject, collectionId: String): Boolean {
        val tabs = data.optJSONArray("tabs") ?: return false
        return (0 until tabs.length()).any { index ->
            val tab = tabs.optJSONObject(index) ?: return@any false
            firstText(tab, "tabId", "clipId", "id") == collectionId
        }
    }

    private fun cleanSearchTitle(value: String): String = value.lineSequence()
        .map(String::trim)
        .filter { line -> line.isNotBlank() && !Regex("^(?:VIP|大会员|会员|独播|付费)$", RegexOption.IGNORE_CASE).matches(clean(line)) }
        .joinToString(" ")
        .let(::clean)

    private fun siteIdFor(url: String): String = when {
        url.contains("iqiyi.com", true) -> "iqiyi"
        url.contains("v.qq.com", true) -> "tencent"
        url.contains("youku.com", true) -> "youku"
        url.contains("bilibili.com", true) || url.contains("b23.tv", true) -> "bilibili"
        else -> "mango"
    }
}
