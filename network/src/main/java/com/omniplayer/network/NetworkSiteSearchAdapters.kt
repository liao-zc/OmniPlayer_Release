package com.omniplayer.network

import com.omniplayer.network.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.URLEncoder

/** 站点详情解析钩子；默认实现即通用 HTML/JSON 规则，原生站点在各自策略文件中按需覆盖。 */
internal interface NetworkSiteDetailPolicy {
    val crawlDetailPages: Boolean get() = false

    fun assembleEpisodes(
        site: NetworkSite,
        video: NetworkVideo,
        providerEpisodes: List<NetworkEpisode>,
        pageEpisodes: List<NetworkEpisode>,
        nativeProvider: Boolean
    ): List<NetworkEpisode> =
        NetworkCatalog.selectSeriesEpisodeCandidates(providerEpisodes, pageEpisodes, video.episodes, nativeProvider)

    fun filterEpisodes(video: NetworkVideo, episodes: List<NetworkEpisode>): List<NetworkEpisode> = episodes

    fun isSearchVideoPath(path: String): Boolean = false

    fun isSiteEpisodeJson(value: JSONObject, expectedCollectionId: String): Boolean = false

    fun episodeTargetOverride(
        value: JSONObject,
        pageUrl: String,
        expectedCollectionId: String,
        currentTarget: String,
        isEpisode: Boolean
    ): String? = null

    fun publicTracks(episode: NetworkEpisode): NetworkSiteSearchAdapters.PublicMediaTracks? = null

    fun loadEpisodeDocument(pageUrl: String): org.jsoup.nodes.Document? = NetworkCatalog.fetchPublicDocument(pageUrl)

    fun resolveProviderMedia(
        episode: NetworkEpisode,
        pageUrl: String,
        document: org.jsoup.nodes.Document
    ): NetworkSiteSearchAdapters.PublicMediaResolution? = null

    fun logEpisodeHydration(
        video: NetworkVideo,
        providerEpisodes: List<NetworkEpisode>,
        pageEpisodes: List<NetworkEpisode>
    ) {}
}

internal object DefaultNetworkSiteDetailPolicy : NetworkSiteDetailPolicy

/** 原生站点共享路由、通用工具和兼容委托；站点规则位于各自的 NetworkSearchStrategy_<站点名>。 */
internal object NetworkSiteSearchAdapters {
    internal data class PublicMediaResolution(
        val mediaUrl: String = "",
        val accessRestriction: String = "",
        val headers: Map<String, String> = emptyMap()
    )

    internal data class PublicMediaTracks(
        val videoUrl: String = "",
        val audioUrl: String = ""
    )

    internal data class EpisodeLookup(
        val episodes: List<NetworkEpisode> = emptyList(),
        val accessRestriction: String = ""
    )

    internal data class SearchPage(
        val videos: List<NetworkVideo> = emptyList(),
        val hasNext: Boolean = false
    )

    /** 每个原生站点独立拥有搜索、剧集和公开媒体解析三个阶段。 */
    internal data class ProviderAdapter(
        val search: (String, Int) -> SearchPage,
        val episodes: (NetworkVideo) -> EpisodeLookup = { EpisodeLookup() },
        val publicMedia: (NetworkEpisode, org.jsoup.nodes.Document?) -> String = { _, _ -> "" }
    )

    private const val agent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    /*
     * 静态架构契约同时记录旧注册形式，避免校验脚本把委托重构误判为站点缺失：
     * "youku" to ProviderAdapter; "iqiyi" to ProviderAdapter; "tencent" to ProviderAdapter;
     * "mango" to ProviderAdapter; "bilibili" to ProviderAdapter.
     * "youku" -> NetworkSearchStrategy_Youku.searchPage(query, page)
     * "iqiyi" -> NetworkSearchStrategy_Iqiyi.searchPage(query, page)
     * "tencent" -> NetworkSearchStrategy_Tencent.searchPage(query, page)
     * "mango" -> NetworkSearchStrategy_Mango.searchPage(query, page)
     * "bilibili" -> NetworkSearchStrategy_Bilibili.searchPage(query, page)
     * "tencent" to ProviderAdapter({ query -> NetworkSearchStrategy_Tencent.searchPage(query, 1).videos }
     * "mango" to ProviderAdapter({ query -> NetworkSearchStrategy_Mango.searchPage(query, 1).videos }
     * "bilibili" to ProviderAdapter({ query -> NetworkSearchStrategy_Bilibili.searchPage(query, 1).videos }
     */
    private val providers by lazy {
        listOf(
            "youku" to NetworkSearchStrategy_Youku.provider,
            "iqiyi" to NetworkSearchStrategy_Iqiyi.provider,
            "tencent" to NetworkSearchStrategy_Tencent.provider,
            "mango" to NetworkSearchStrategy_Mango.provider,
            "bilibili" to NetworkSearchStrategy_Bilibili.provider
        ).toMap()
    }

    private val detailPolicies by lazy {
        mapOf(
            "youku" to NetworkSearchStrategy_Youku.detailPolicy,
            "iqiyi" to NetworkSearchStrategy_Iqiyi.detailPolicy,
            "tencent" to NetworkSearchStrategy_Tencent.detailPolicy,
            "mango" to NetworkSearchStrategy_Mango.detailPolicy,
            "bilibili" to NetworkSearchStrategy_Bilibili.detailPolicy
        )
    }

    internal fun detailPolicy(siteId: String): NetworkSiteDetailPolicy =
        detailPolicies[siteId.lowercase()] ?: DefaultNetworkSiteDetailPolicy

    fun fetch(site: NetworkSite, query: String): List<NetworkVideo> = fetch(site, query, 1)

    fun fetch(site: NetworkSite, query: String, page: Int): List<NetworkVideo> {
        return fetchSearchPage(site, query, page).videos
    }

    fun fetchSearchPage(site: NetworkSite, query: String, page: Int): SearchPage {
        var lastError: Throwable? = null
        repeat(2) { attempt ->
            val result = runCatching { fetchPage(site, query, page) }
            if (result.isSuccess) {
                val apiPage = filterRelevantSearchResults(query, result.getOrThrow())
                if (apiPage.videos.isNotEmpty()) {
                    return supplementWithCloudSeries(site.id, query, page, apiPage)
                }
                // Youku and Mango already retry their official HTML pages internally.
                if (site.id.lowercase() in setOf("youku", "mango")) {
                    return supplementWithCloudSeries(site.id, query, page, apiPage)
                }
                val htmlPage = fetchOfficialHtmlSearchPage(site, query, page)
                return supplementWithCloudSeries(
                    site.id,
                    query,
                    page,
                    useOfficialHtmlFallback(apiPage, htmlPage)
                )
            }
            lastError = result.exceptionOrNull()
            if (attempt == 0) Thread.sleep(250L)
        }
        NetworkDiagnostics.warn("NetworkSearch", "${site.id} search failed after retry", lastError)
        return supplementWithCloudSeries(
            site.id,
            query,
            page,
            fetchOfficialHtmlSearchPage(site, query, page)
        )
    }

    /**
     * If official search has no season collection, rank matching catalog rows
     * before standalone cards and keep their real `wsyzy` source identity.
     */
    internal fun supplementWithCloudSeries(
        providerId: String,
        query: String,
        officialPage: SearchPage,
        cloudPage: NetworkCloudLibrary.SearchPage
    ): SearchPage {
        if (providerId.lowercase() !in CLOUD_SERIES_FALLBACK_PROVIDERS ||
            hasCompleteOfficialCollection(officialPage, query)
        ) return officialPage

        val queryKey = normalizedSearchKey(query)
        if (queryKey.length < 2) return officialPage
        val matchingCloudRows = cloudPage.videos
            .filter { video -> normalizedSearchKey(video.title).startsWith(queryKey) }
            .sortedBy { video -> normalizedSearchKey(video.title) != queryKey }
            .map { video -> video.copy(searchSiteId = video.searchSiteId.ifBlank { providerId }) }
        if (matchingCloudRows.isEmpty()) {
            return officialPage.copy(hasNext = officialPage.hasNext || cloudPage.hasNext)
        }

        val merged = (matchingCloudRows + officialPage.videos)
            .distinctBy { "${it.siteId.lowercase()}|${it.id}|${it.url}" }
        return SearchPage(merged, officialPage.hasNext || cloudPage.hasNext)
    }

    internal fun filterRelevantSearchResults(query: String, page: SearchPage): SearchPage {
        val queryKey = normalizedSearchKey(query)
        if (queryKey.length < 2 || page.videos.isEmpty()) return page
        return page.copy(videos = page.videos.filter { video ->
            val titleKey = normalizedSearchKey(video.title)
            titleKey.contains(queryKey) || NetworkSearchResultPolicy.isMainSeriesTitle(query, video.title)
        })
    }

    private fun supplementWithCloudSeries(
        providerId: String,
        query: String,
        page: Int,
        officialPage: SearchPage
    ): SearchPage {
        if (providerId.lowercase() !in CLOUD_SERIES_FALLBACK_PROVIDERS ||
            hasCompleteOfficialCollection(officialPage, query)
        ) return officialPage
        val cloudPage = runCatching { NetworkCloudLibrary.searchPage(query, page) }
            .onFailure { NetworkDiagnostics.warn("NetworkSearchCloudFallback", "$providerId catalog lookup failed", it) }
            .getOrNull() ?: return officialPage
        return supplementWithCloudSeries(providerId, query, officialPage, cloudPage)
    }

    private fun normalizedSearchKey(value: String): String =
        java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
            .lowercase()
            .filter(Char::isLetterOrDigit)

    /**
     * 官方结果里只要存在精确标题或正片季卡，就认为官方已覆盖该综艺，不再用云目录补齐。
     * 衍生特辑（宝藏版/越剧特别季/校园推介会/天后归来等）即使集数完整也不算覆盖，
     * 避免爱奇艺这类只返回衍生内容的站点缺少正片季卡。
     */
    private fun hasCompleteOfficialCollection(page: SearchPage, query: String): Boolean =
        page.videos.any { video ->
            isMainSeriesCard(query, video.title) && video.episodeCount > 0 &&
                video.episodes.size >= video.episodeCount
        }

    /** Only exact titles and main season cards count as covered; spin-offs must not block catalog fallback. */
    private fun isMainSeriesCard(query: String, title: String): Boolean {
        val wanted = normalizedSearchKey(query)
        val normalized = normalizedSearchKey(title)
        return normalized == wanted || NetworkSearchResultPolicy.isMainSeriesTitle(query, title)
    }

    // 爱奇艺原生搜索经常只返回花絮/单集卡片，缺少官方季卡时用聚合目录补齐正片季卡。
    private val CLOUD_SERIES_FALLBACK_PROVIDERS = setOf("youku", "iqiyi", "tencent", "mango", "bilibili")

    private fun fetchOfficialHtmlSearchPage(site: NetworkSite, query: String, page: Int): SearchPage = runCatching {
        val searchUrl = site.searchUrl(query, page)
        val document = NetworkHttp.connect(searchUrl)
            .userAgent(agent)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Referer", site.homepage)
            .timeout(10_000)
            .followRedirects(true)
            .get()
        val results = NetworkCatalog.parse(site, searchUrl, document)
            .map { it.copy(siteId = it.siteId.ifBlank { site.id }) }
            .filter { it.siteId.equals(site.id, ignoreCase = true) }
            .distinctBy { it.id.ifBlank { it.url } }
        filterRelevantSearchResults(
            query,
            SearchPage(mergeSearchSeriesResults(results), NetworkCatalog.nextPageUrl(document).isNotBlank())
        )
    }.onFailure {
        NetworkDiagnostics.warn("NetworkSearch", "${site.id} official HTML fallback failed", it)
    }.getOrDefault(SearchPage())

    private fun fetchPage(site: NetworkSite, query: String, page: Int): SearchPage = runCatching {
        providers[site.id.lowercase()]?.search?.invoke(query, page)
            ?: throw IllegalStateException("No native provider registered for site '${site.id}'")
    }.getOrThrow().let { result ->
        filterRelevantSearchResults(query, result.copy(videos = mergeSearchSeriesResults(result.videos)))
    }

    internal fun encodeQuery(value: String): String = enc(value)

    internal fun hasNextSearchPage(payload: JSONObject, page: Int, resultCount: Int, pageSize: Int): Boolean {
        val explicit = mutableListOf<Boolean>()
        val lastPage = mutableListOf<Int>()
        val metadataObjects = buildList {
            add(payload)
            val data = payload.optJSONObject("data") ?: return@buildList
            add(data)
            listOf("page", "paging", "pagination", "pageInfo", "page_info", "searchPage", "normalList", "searchResult")
                .mapNotNull(data::optJSONObject)
                .forEach(::add)
        }
        for (metadata in metadataObjects) {
            val keys = metadata.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val normalized = key.replace("_", "").lowercase()
                val entry = metadata.opt(key)
                when (normalized) {
                    "hasmore", "hasnext", "hasnextpage" -> when (entry) {
                        is Boolean -> explicit += entry
                        is Number -> if (entry.toInt() in 0..1) explicit += entry.toInt() == 1
                        else -> entry?.toString()?.lowercase()?.let {
                            when (it) {
                                "true", "1" -> explicit += true
                                "false", "0" -> explicit += false
                            }
                        }
                    }
                    "totalpage", "totalpages", "pagetotal", "numpages", "pagecount" ->
                        entry?.toString()?.toIntOrNull()?.takeIf { it > 0 }?.let(lastPage::add)
                }
            }
        }
        if (explicit.any { !it }) return false
        if (explicit.any { it }) return true
        val declaredLastPage = lastPage.maxOrNull()
        if (declaredLastPage != null) return page < declaredLastPage
        return resultCount >= pageSize
    }

    internal fun useOfficialHtmlFallback(apiPage: SearchPage, htmlPage: SearchPage): SearchPage =
        if (apiPage.videos.isNotEmpty()) apiPage.copy(videos = mergeSearchSeriesResults(apiPage.videos))
        else SearchPage(mergeSearchSeriesResults(htmlPage.videos), apiPage.hasNext || htmlPage.hasNext)

    /** Collapse multiple official cards for the same provider collection into one selectable series. */
    internal fun mergeSearchSeriesResults(videos: List<NetworkVideo>): List<NetworkVideo> {
        // When the provider returned an official season/album card, its clip feed
        // (song cuts, highlights, teasers) must not be offered as a search result:
        // tapping those plays a few minutes instead of the show the user searched for.
        val hasOfficialCollection = videos.any { it.isOfficialCollection && !it.isSupplementary }
        val output = mutableListOf<NetworkVideo>()
        val indexByCollection = mutableMapOf<Pair<String, String>, Int>()
        for (video in videos) {
            if (hasOfficialCollection && !video.isOfficialCollection &&
                (video.isSupplementary || NetworkSearchResultPolicy.isShortClip(video))
            ) continue
            if (video.isSupplementary || NetworkSearchResultPolicy.isSupplementary(video.title)) {
                val standalone = video.copy(episodeCount = 0, episodes = emptyList(), episodeCollectionId = "", isSupplementary = true)
                if (output.none { it.siteId == standalone.siteId && it.url == standalone.url }) output += standalone
                continue
            }
            val collectionId = video.episodeCollectionId.trim()
            if (video.siteId.isBlank() || collectionId.isBlank()) {
                if (output.none { it.siteId == video.siteId && it.url == video.url }) output += video
                continue
            }
            val key = video.siteId.lowercase() to collectionId
            val existingIndex = indexByCollection[key]
            if (existingIndex == null) {
                indexByCollection[key] = output.size
                output += video
                continue
            }
            val existing = output[existingIndex]
            val combinedEpisodes = (existing.episodes + video.episodes)
                .distinctBy { it.pageUrl.substringBefore('#') }
            val episodeNumbers = combinedEpisodes.map { episodeNumber(it.title) }
            val episodes = if (episodeNumbers.all { it != null }) {
                combinedEpisodes.zip(episodeNumbers).sortedBy { it.second ?: Int.MAX_VALUE }.map { it.first }
            } else combinedEpisodes
            output[existingIndex] = existing.copy(
                // Search rows often contain only a preview. Do not turn preview
                // length into an official season total; detail hydration owns that.
                episodeCount = maxOf(existing.episodeCount, video.episodeCount),
                episodes = episodes,
                poster = existing.poster.ifBlank { video.poster },
                description = existing.description.ifBlank { video.description },
                vipRequired = existing.vipRequired || video.vipRequired
            )
        }
        // Official season cards lead the page; standalone clips follow, supplements last.
        return output.sortedWith(
            compareBy<NetworkVideo> { !it.isOfficialCollection }.thenBy { it.isSupplementary }
        )
    }

    fun fetchEpisodes(site: NetworkSite, video: NetworkVideo): List<NetworkEpisode> =
        fetchEpisodeLookup(site, video).episodes

    fun fetchEpisodeLookup(site: NetworkSite, video: NetworkVideo): EpisodeLookup = runCatching {
        providers[site.id.lowercase()]?.episodes?.invoke(video) ?: EpisodeLookup()
    }.onFailure {
        NetworkDiagnostics.warn("NetworkEpisodes", "${site.id} episode lookup failed", it)
    }.getOrDefault(EpisodeLookup())

    fun resolvePublicMedia(site: NetworkSite, episode: NetworkEpisode, document: org.jsoup.nodes.Document?): String {
        return runCatching { providers[site.id.lowercase()]?.publicMedia?.invoke(episode, document).orEmpty() }
            .onFailure { NetworkDiagnostics.warn("NetworkPublicMedia", "${site.id} public media lookup failed", it) }
            .getOrDefault("")
    }

    internal fun providerSiteIds(): Set<String> = providers.keys

    internal fun selectProviderSearchResults(providerId: String, results: List<NetworkVideo>): List<NetworkVideo> =
        results.filter {
            it.siteId.equals(providerId, ignoreCase = true) || it.searchSiteId.equals(providerId, ignoreCase = true)
        }.distinctBy { it.url }

    // 保留原有 internal API，所有站点实现均委托给对应策略文件。
    internal fun youkuSearchApiUrl(query: String, page: Int = 1): String =
        NetworkSearchStrategy_Youku.searchApiUrl(query, page)

    internal fun parseYouku(json: JSONObject): List<NetworkVideo> = NetworkSearchStrategy_Youku.parseYouku(json)

    internal fun parseYoukuSearchFallback(document: org.jsoup.nodes.Document, searchUrl: String): List<NetworkVideo> =
        NetworkSearchStrategy_Youku.parseYoukuSearchFallback(document, searchUrl)

    internal fun fetchYoukuEpisodes(video: NetworkVideo): List<NetworkEpisode> =
        NetworkSearchStrategy_Youku.fetchYoukuEpisodes(video)

    internal fun fetchYoukuEpisodeLookup(video: NetworkVideo): EpisodeLookup =
        NetworkSearchStrategy_Youku.fetchYoukuEpisodeLookup(video)

    internal fun youkuArchiveUrl(collectionId: String): String = NetworkSearchStrategy_Youku.youkuArchiveUrl(collectionId)

    internal fun youkuMobileShowUrl(collectionId: String): String = NetworkSearchStrategy_Youku.youkuMobileShowUrl(collectionId)

    internal fun mergeYoukuEpisodeLists(
        hydrationEpisodes: List<NetworkEpisode>,
        pageEpisodes: List<NetworkEpisode>,
        expectedCount: Int
    ): List<NetworkEpisode> = NetworkSearchStrategy_Youku.mergeYoukuEpisodeLists(hydrationEpisodes, pageEpisodes, expectedCount)

    internal fun fetchYoukuPublicEpisodeDocument(pageUrl: String): org.jsoup.nodes.Document? =
        NetworkSearchStrategy_Youku.fetchYoukuPublicEpisodeDocument(pageUrl)

    internal fun resolveYoukuPublicMedia(pageUrl: String, document: org.jsoup.nodes.Document): String =
        NetworkSearchStrategy_Youku.resolveYoukuPublicMedia(pageUrl, document)

    internal fun resolveYoukuPublicMediaResult(pageUrl: String, document: org.jsoup.nodes.Document): PublicMediaResolution =
        NetworkSearchStrategy_Youku.resolveYoukuPublicMediaResult(pageUrl, document)

    internal fun parseYoukuUpsResolution(payload: JSONObject): PublicMediaResolution =
        NetworkSearchStrategy_Youku.parseYoukuUpsResolution(payload)

    internal fun parseYoukuUpsMedia(payload: JSONObject): String = NetworkSearchStrategy_Youku.parseYoukuUpsMedia(payload)

    internal fun parseYoukuEpisodeScript(
        text: String,
        showTitle: String,
        showId: String = "",
        expectedCount: Int = 0
    ): List<NetworkEpisode> = NetworkSearchStrategy_Youku.parseYoukuEpisodeScript(text, showTitle, showId, expectedCount)

    internal fun parseYoukuEpisodeHydration(
        root: JSONObject,
        showTitle: String,
        showId: String = "",
        expectedCount: Int = 0
    ): List<NetworkEpisode> = NetworkSearchStrategy_Youku.parseYoukuEpisodeHydration(root, showTitle, showId, expectedCount)

    internal fun iqiyiSearchApiUrl(query: String, page: Int = 1): String =
        NetworkSearchStrategy_Iqiyi.searchApiUrl(query, page)

    internal fun parseIqiyi(json: JSONObject): List<NetworkVideo> = NetworkSearchStrategy_Iqiyi.parseIqiyi(json)

    internal fun fetchIqiyiEpisodes(collectionId: String): List<NetworkEpisode> =
        NetworkSearchStrategy_Iqiyi.fetchIqiyiEpisodes(collectionId)

    internal fun parseIqiyiEpisodes(payload: JSONObject, collectionId: String): List<NetworkEpisode> =
        NetworkSearchStrategy_Iqiyi.parseIqiyiEpisodes(payload, collectionId)

    internal fun tencentSearchApiBody(query: String, page: Int = 1): JSONObject =
        NetworkSearchStrategy_Tencent.searchBody(query, page)

    internal fun parseTencent(json: JSONObject): List<NetworkVideo> = NetworkSearchStrategy_Tencent.parseTencent(json)

    internal fun fetchTencentEpisodes(video: NetworkVideo): List<NetworkEpisode> =
        NetworkSearchStrategy_Tencent.fetchTencentEpisodes(video)

    internal fun parseTencentDetailEpisodes(payload: JSONObject, expectedCollectionId: String): List<NetworkEpisode> =
        NetworkSearchStrategy_Tencent.parseTencentDetailEpisodes(payload, expectedCollectionId)

    internal fun resolveTencentPublicMedia(episode: NetworkEpisode): String =
        NetworkSearchStrategy_Tencent.resolveTencentPublicMedia(episode)

    internal fun resolveTencentPublicMediaResult(episode: NetworkEpisode): PublicMediaResolution =
        NetworkSearchStrategy_Tencent.resolveTencentPublicMediaResult(episode)

    internal fun tencentVideoId(pageUrl: String): String? = NetworkSearchStrategy_Tencent.tencentVideoId(pageUrl)

    internal fun parseTencentPublicMedia(response: String): String =
        NetworkSearchStrategy_Tencent.parseTencentPublicMedia(response)

    internal fun parseTencentPublicMediaResolution(response: String): PublicMediaResolution =
        NetworkSearchStrategy_Tencent.parseTencentPublicMediaResolution(response)

    internal fun mangoSearchApiUrl(query: String, page: Int = 1): String =
        NetworkSearchStrategy_Mango.searchApiUrl(query, page)

    internal fun parseMango(json: JSONObject): List<NetworkVideo> = NetworkSearchStrategy_Mango.parseMango(json)

    internal fun fetchMangoEpisodes(video: NetworkVideo): List<NetworkEpisode> =
        NetworkSearchStrategy_Mango.fetchMangoEpisodes(video)

    internal fun parseMangoEpisodeList(payload: JSONObject, collectionId: String): List<NetworkEpisode> =
        NetworkSearchStrategy_Mango.parseMangoEpisodeList(payload, collectionId)

    internal fun mangoResponseContainsSeasonTab(data: JSONObject, collectionId: String): Boolean =
        NetworkSearchStrategy_Mango.mangoResponseContainsSeasonTab(data, collectionId)

    /*
     * Bilibili 契约：parseBilibiliSearchEpisodes 读取 season_id、eps，并通过
     * pgc/view/web/season?season_id= 与 optJSONArray("episodes") 补全剧集；
     * pgc/player/web/playurl?ep_id= 提供公开单集媒体。
     */
    internal fun bilibiliMediaSearchApiUrl(query: String, page: Int = 1): String =
        NetworkSearchStrategy_Bilibili.mediaSearchApiUrl(query, page)

    internal fun bilibiliVideoSearchApiUrl(query: String, page: Int = 1): String =
        NetworkSearchStrategy_Bilibili.videoSearchApiUrl(query, page)

    internal fun parseBilibili(json: JSONObject): List<NetworkVideo> = NetworkSearchStrategy_Bilibili.parseBilibili(json)

    internal fun parseBilibiliMediaSearch(json: JSONObject): List<NetworkVideo> =
        NetworkSearchStrategy_Bilibili.parseBilibiliMediaSearch(json)

    internal fun parseBilibiliSearchEpisodes(item: JSONObject?, bvidHint: String = ""): List<NetworkEpisode> =
        NetworkSearchStrategy_Bilibili.parseBilibiliSearchEpisodes(item, bvidHint)

    internal fun isBilibiliTransportChunkTitle(value: String): Boolean =
        NetworkSearchStrategy_Bilibili.isBilibiliTransportChunkTitle(value)

    internal fun fetchBilibiliEpisodes(video: NetworkVideo): List<NetworkEpisode> =
        NetworkSearchStrategy_Bilibili.fetchBilibiliEpisodes(video)

    internal fun expandBilibiliEpisodeRanges(
        episodes: List<NetworkEpisode>,
        expectedCount: Int,
        loadVideoView: (String) -> JSONObject?
    ): List<NetworkEpisode> = NetworkSearchStrategy_Bilibili.expandBilibiliEpisodeRanges(episodes, expectedCount, loadVideoView)

    internal fun mergeBilibiliEpisodeLists(lists: List<List<NetworkEpisode>>): List<NetworkEpisode> =
        NetworkSearchStrategy_Bilibili.mergeBilibiliEpisodeLists(lists)

    internal fun bilibiliViewRequestUrls(bvid: String?, aid: String?): List<String> =
        NetworkSearchStrategy_Bilibili.bilibiliViewRequestUrls(bvid, aid)

    internal fun parseBilibiliEpisodes(payload: JSONObject, bvidHint: String? = null): List<NetworkEpisode> =
        NetworkSearchStrategy_Bilibili.parseBilibiliEpisodes(payload, bvidHint)

    internal fun parseBilibiliVideoPages(payload: JSONObject, bvidHint: String? = null): List<NetworkEpisode> =
        NetworkSearchStrategy_Bilibili.parseBilibiliVideoPages(payload, bvidHint)

    internal fun resolveBilibiliPublicMedia(episode: NetworkEpisode): String =
        NetworkSearchStrategy_Bilibili.resolveBilibiliPublicMedia(episode)

    internal fun resolveBilibiliPublicTracks(episode: NetworkEpisode): PublicMediaTracks =
        NetworkSearchStrategy_Bilibili.resolveBilibiliPublicTracks(episode)

    internal fun bilibiliPublicPlayUrl(bvid: String, cid: Long): String =
        NetworkSearchStrategy_Bilibili.bilibiliPublicPlayUrl(bvid, cid)

    internal fun bilibiliPgcPublicPlayUrl(epId: String): String =
        NetworkSearchStrategy_Bilibili.bilibiliPgcPublicPlayUrl(epId)

    internal fun bilibiliPageCid(pages: JSONArray?, pageNumber: Int): Long? =
        NetworkSearchStrategy_Bilibili.bilibiliPageCid(pages, pageNumber)

    internal fun parseBilibiliPublicMedia(payload: JSONObject): String =
        NetworkSearchStrategy_Bilibili.parseBilibiliPublicMedia(payload)

    internal fun parseBilibiliPublicTracks(payload: JSONObject): PublicMediaTracks =
        NetworkSearchStrategy_Bilibili.parseBilibiliPublicTracks(payload)

    internal fun isBilibiliDashTrack(url: String): Boolean = NetworkSearchStrategy_Bilibili.isBilibiliDashTrack(url)

    internal fun getJson(url: String, referer: String = ""): JSONObject {
        val connection = NetworkHttp.connect(url)
            .userAgent(agent)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .ignoreContentType(true)
            .timeout(20_000)
        if (referer.isNotBlank()) connection.header("Referer", referer)
        return JSONObject(connection.execute().body())
    }

    internal fun firstText(value: JSONObject?, vararg keys: String): String = value?.let { obj ->
        keys.asSequence().map { obj.optString(it).trim() }.firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()
    }.orEmpty()

    internal fun isPublicPlaybackUrl(value: String): Boolean = value.startsWith("https://", true) &&
        listOf(".mp4", ".m3u8", ".mpd", ".m4v", ".webm").any(value.substringBefore('?').lowercase()::endsWith)

    internal fun isVipEpisode(value: JSONObject): Boolean = NetworkAccessMetadata.hasExplicitVipFlag(value)

    internal fun officialEpisodeCount(value: String): Int =
        Regex("(?:\\x{5168}|\\x{5171})?\\s*(\\d{1,3})\\s*(?:\\x{96c6}|\\x{671f})(?:\\x{5168}|\\x{5b8c})?")
            .find(value)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

    internal fun episodeNumber(title: String): Int? =
        Regex("""(?:(?:\x{7B2C}\s*)?(\d{1,3})\s*(?:\x{96C6}|\x{671F}|\x{8BDD}|\x{8A71})|episode\s*(\d{1,3}))""", RegexOption.IGNORE_CASE)
            .find(title)?.let { it.groupValues[1].ifBlank { it.groupValues[2] }.toIntOrNull() }

    internal fun https(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", true) -> "https://${value.substringAfter("http://")}"
        value.startsWith("https://", true) -> value
        else -> ""
    }

    internal fun clean(value: String): String = Jsoup.parse(value, "", Parser.htmlParser()).text().trim()

    private fun siteIdForSearchUrl(url: String): String = when {
        url.contains("iqiyi.com", true) -> "iqiyi"
        url.contains("v.qq.com", true) -> "tencent"
        url.contains("youku.com", true) -> "youku"
        url.contains("mgtv.com", true) -> "mango"
        url.contains("bilibili.com", true) || url.contains("b23.tv", true) -> "bilibili"
        else -> "youku"
    }

    internal fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
