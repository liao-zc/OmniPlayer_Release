package com.omniplayer.network

import com.omniplayer.network.model.*

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

internal data class EpisodeMediaResolution(
    val mediaUrl: String = "",
    val accessRestriction: String = "",
    val audioUrl: String = ""
)

/** Turns a site's public home/search page into native app cards. It does not run site scripts or load ad frames. */
object NetworkCatalog {
    private val browserAgent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    fun fetch(site: NetworkSite, pageUrl: String): List<NetworkVideo> {
        return fetchPage(site, pageUrl).videos
    }

    fun fetchPage(site: NetworkSite, pageUrl: String): NetworkSearchPage {
        val query = extractSearchQuery(pageUrl)
        val page = extractSearchPage(pageUrl)
        if (site.id == "wsyzy") {
            val cloudPage = NetworkCloudLibrary.searchPage(query, page)
            val nextUrl = site.searchUrl(query, page + 1).takeIf { cloudPage.hasNext }.orEmpty()
            return NetworkSearchPage(cloudPage.videos, cloudPage.page, cloudPage.page > 1, cloudPage.hasNext, nextUrl)
        }
        if (site.id in NetworkSiteSearchAdapters.providerSiteIds() && query.isNotBlank()) {
            val providerPage = NetworkSiteSearchAdapters.fetchSearchPage(site, query, page)
            val native = providerPage.videos
                .map { it.copy(siteId = it.siteId.ifBlank { site.id }) }
                .distinctBy { it.id.ifBlank { it.url } }
            val nextUrl = site.searchUrl(query, page + 1).takeIf { providerPage.hasNext }.orEmpty()
            return NetworkSearchPage(native, page, page > 1, providerPage.hasNext, nextUrl)
        }
        val document = fetchDocument(pageUrl)
        val videos = parse(site, pageUrl, document).distinctBy { it.id.ifBlank { it.url } }
        val nextUrl = nextPageUrl(document)
        return NetworkSearchPage(videos, page, page > 1, nextUrl.isNotBlank(), nextUrl)
    }

    internal fun nextPageUrl(document: org.jsoup.nodes.Document): String {
        val nextLink = document.selectFirst("a[rel=next], link[rel=next], a.next, .pagination a.next")
            ?: document.select("a[href]").firstOrNull { it.text().contains("下一页") }
        return nextLink?.absUrl("href").orEmpty()
    }

    internal fun extractSearchPage(pageUrl: String): Int = runCatching {
        val uri = URI(pageUrl)
        uri.rawQuery.orEmpty().split('&')
            .firstOrNull { it.substringBefore('=').lowercase() in setOf("page", "p", "pagenum", "pageno", "pg", "pn", "currentpage") }
            ?.substringAfter('=', "")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    }.getOrDefault(1)

    internal fun extractSearchQuery(pageUrl: String): String = runCatching {
        val uri = URI(pageUrl)
        val queryValue = uri.rawQuery.orEmpty().split('&')
            .firstOrNull { it.substringBefore('=').lowercase() in setOf("q", "key", "keyword", "k") }
            ?.substringAfter('=', "")
        if (!queryValue.isNullOrBlank()) {
            return@runCatching java.net.URLDecoder.decode(queryValue, Charsets.UTF_8.name())
        }

        val path = uri.rawPath.orEmpty()
        val routeQuery = Regex("(?:^|/)q_(.+)$").find(path)?.groupValues?.getOrNull(1)
        if (!routeQuery.isNullOrBlank()) {
            return@runCatching java.net.URLDecoder.decode(routeQuery, Charsets.UTF_8.name())
        }

        Regex("(?:^|/)([^/?&]+)$").find(path)?.groupValues?.getOrNull(1)
            ?.replace('_', ' ')
            ?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8.name()) }
            .orEmpty()
    }.getOrDefault("")

    private fun fetchDocument(pageUrl: String): org.jsoup.nodes.Document = NetworkHttp.connect(pageUrl)
        .userAgent(browserAgent).timeout(20_000).followRedirects(true)
        .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.5")
        .header("Referer", runCatching { URI(pageUrl).let { "${it.scheme}://${it.host}/" } }.getOrDefault(pageUrl))
        .get()

    internal fun parse(site: NetworkSite, pageUrl: String, document: org.jsoup.nodes.Document): List<NetworkVideo> {
        val rootHost = registrableHost(site.homepage)
        val rules = NetworkSiteAdapters.forSite(site.id)
        val found = linkedMapOf<String, NetworkVideo>()
        // A lot of modern video sites render their cards from hydration data instead of
        // putting them in the initial HTML. Read structured/hydration JSON as well as DOM.
        document.select("script").forEach { script ->
            val type = script.attr("type").lowercase()
            val id = script.id().lowercase()
            val data = script.data().ifBlank { script.html() }.trim()
            val isStructured = type.contains("json") || id.contains("initial") || id.contains("state") ||
                id.contains("data") || id.contains("next") || id.contains("nuxt") || data.contains("__INITIAL_DATA__")
            if (isStructured) jsonPayloads(data).forEach { payload ->
                runCatching { collectJson(JSONObject(payload), rootHost, pageUrl, found) }
                runCatching { collectJson(JSONArray(payload), rootHost, pageUrl, found) }
            }
        }
        val cards = document.select(rules.searchCards)
        cards.forEach { card -> (card.selectFirst("a[href]") ?: card.takeIf { it.tagName() == "a" && it.hasAttr("href") })
            ?.let { addAnchor(it, card, pageUrl, rootHost, rules, found) } }
        document.select("article, [class*=video-card], [class*=video_item], [class*=video-item], [class*=search-item], [class*=result-item], [data-video-id], [data-aid], [class*=video-list] li, [class*=video-list] [class*=item]")
            .forEach { card -> (card.selectFirst("a[href]") ?: card.takeIf { it.tagName() == "a" && it.hasAttr("href") })
                ?.let { addAnchor(it, card, pageUrl, rootHost, rules, found) } }
        document.select("a[href]").forEach { anchor ->
            if (anchor.selectFirst("img") != null && cards.none { it.selectFirst("a[href]") == anchor }) {
                addAnchor(anchor, anchor, pageUrl, rootHost, rules, found)
            }
        }
        return found.values.filterNot { isRestricted(it.title, it.url) }
    }

    private fun addAnchor(anchor: org.jsoup.nodes.Element, card: org.jsoup.nodes.Element, pageUrl: String, rootHost: String, rules: NetworkSiteRules, found: LinkedHashMap<String, NetworkVideo>) {
        val href = anchor.absUrl("href").substringBefore('#')
        if (!isSitePage(href, rootHost) || href.trimEnd('/') == pageUrl.trimEnd('/') || isRestricted(anchor.text(), href)) return
        val image = card.selectFirst(rules.posterSelectors) ?: anchor.selectFirst(rules.posterSelectors)
        val title = sequenceOf(
            anchor.attr("title"), anchor.attr("aria-label"), anchor.attr("data-title"), anchor.attr("data-name"),
            card.attr("data-title"), card.attr("data-name"), image?.attr("alt").orEmpty(),
            card.selectFirst(rules.titleSelectors)?.text().orEmpty(), card.selectFirst("h1,h2,h3,h4,[class*=title],[class*=name]")?.text().orEmpty(), anchor.text()
        ).map(::cleanSearchResultTitle).firstOrNull { it.length >= 2 && !isNavigationText(it) && !isRestricted(it, href) } ?: return
        val poster = sequenceOf(image?.absUrl("src").orEmpty(), image?.absUrl("data-src").orEmpty(), image?.absUrl("data-original").orEmpty(), image?.absUrl("data-lazy-src").orEmpty())
            .firstOrNull(String::isNotBlank).orEmpty()
        val description = card.selectFirst("p,[class*=desc],[class*=intro]")?.text()?.trim().orEmpty()
            .takeUnless { isRestricted(it, href) }.orEmpty()
        val key = href.substringBefore('?')
        if (found.size < 120) found.putIfAbsent(key, NetworkVideo(key, title.take(160), href, poster, description))
    }

    internal fun cleanSearchResultTitle(value: String): String = value.lineSequence()
        .map(String::trim)
        .filterNot { it.matches(Regex("^(?:VIP|会员|独播|付费)$", RegexOption.IGNORE_CASE)) }
        .joinToString(" ")
        .replace(Regex("\\s+(?:VIP|会员|独播|付费)$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun fetchDetail(site: NetworkSite, video: NetworkVideo): NetworkDetail {
        if (site.id == "wsyzy") return NetworkCloudLibrary.fetchDetail(video)
        // Native adapters retain provider and collection identity; custom sites
        // fall back to the bounded same-site detail and expansion-page crawler.
        val provider = NetworkSites.defaults.firstOrNull { it.id == video.siteId } ?: site
        val nativeProvider = provider.id in NetworkSiteSearchAdapters.providerSiteIds()
        val episodeLookup = NetworkSiteSearchAdapters.fetchEpisodeLookup(provider, video)
        val providerEpisodes = episodeLookup.episodes
        // A generic page crawl can follow neighboring-season tabs or recommendation
        // links. Native providers use their own collection IDs and URLs; only custom
        // sites use the generic expansion crawler.
        // Tencent's search payload caps the inline episode preview. Its official
        // detail page and explicit "more episodes" links can supply the remainder.
        val pages = if (!nativeProvider || provider.id == "tencent") fetchEpisodePages(provider, video) else emptyList()
        val pageDetail = pages.firstOrNull()
        if (provider.id == "youku") NetworkDiagnostics.info("NetworkEpisodeHydration", "source=${video.url} id=${video.episodeCollectionId} api=${providerEpisodes.size} pages=${pages.sumOf { it.episodes.size }} preview=${video.episodes.size}")
        // A provider adapter's episode rows are tied to the selected provider
        // result/collection. Do not mix them with generic page links or search
        // previews, which can contain adjacent seasons and recommendations.
        val pageEpisodes = pages.flatMap { it.episodes }
        val allEpisodes = when (provider.id) {
            "tencent" -> providerEpisodes + pageEpisodes
            "iqiyi" -> selectIqiyiEpisodeCandidates(provider, video, providerEpisodes)
            else -> selectSeriesEpisodeCandidates(providerEpisodes, pageEpisodes, video.episodes, nativeProvider)
        }
        // Mango detail HTML contains season tabs and recommendations. Its episode API
        // identifies the selected series through clipId; do not merge neighboring seasons.
        val scopedEpisodes = if (provider.id == "mango" && video.episodeCollectionId.isNotBlank()) {
            allEpisodes.filter { episode ->
                val episodeCollection = Regex("mgtv\\.com/b/(\\d+)/").find(episode.pageUrl)?.groupValues?.getOrNull(1)
                episodeCollection == null || episodeCollection == video.episodeCollectionId
            }
        } else allEpisodes
        val providerSafeEpisodes = if (provider.id == "bilibili") {
            filterBilibiliTransportEpisodes(scopedEpisodes)
        } else scopedEpisodes
        val inheritSeriesAccess = video.vipRequired && providerSafeEpisodes.none(NetworkEpisode::accessClassified)
        val episodes = mergeEpisodes(providerSafeEpisodes.map { episode ->
            if (inheritSeriesAccess) episode.copy(vipRequired = true, accessClassified = true) else episode
        })
        val enrichedVideo = (pageDetail?.video ?: video).copy(
            episodeCount = maxOf(video.episodeCount, pageDetail?.video?.episodeCount ?: 0, episodes.size),
            episodes = episodes,
            vipRequired = video.vipRequired || pageDetail?.video?.vipRequired == true
        )
        // Standalone search hits (including member-only clips) still need a usable
        // official page link in the app when the provider exposes no episode API.
        val selectableEpisodes = ensureSelectableEpisodes(provider, video, episodes)
        val groups = if (selectableEpisodes.isEmpty()) emptyList() else listOf(NetworkEpisodeGroup("剧集", selectableEpisodes))
        return NetworkDetail(
            enrichedVideo,
            pageDetail?.description.orEmpty().ifBlank { video.description },
            groups,
            accessRestriction = episodeLookup.accessRestriction
        )
    }

    fun isGroupedEpisodeLabel(title: String): Boolean = Regex(
        "(?<!\\d)\\d{1,3}\\s*[-\\uFF0D\\u2013\\u2014~\\uFF5E\\u81F3\\u5230]\\s*\\d{1,3}\\s*(?:\\u96C6|\\u671F|\\u8BDD|\\u8A71)"
    ).containsMatchIn(title)

    internal fun filterBilibiliTransportEpisodes(episodes: List<NetworkEpisode>): List<NetworkEpisode> =
        episodes.filterNot { episode ->
            isGroupedEpisodeLabel(episode.title) ||
                NetworkSiteSearchAdapters.isBilibiliTransportChunkTitle(episode.title)
        }

    internal fun ensureSelectableEpisodes(site: NetworkSite, video: NetworkVideo, episodes: List<NetworkEpisode>): List<NetworkEpisode> {
        if (episodes.isNotEmpty() || video.episodeCount > 0 || !isSitePage(video.url, registrableHost(site.homepage))) return episodes
        return listOf(NetworkEpisode(video.id, video.title, video.url, isVipRequired(video.title + " " + video.description)))
    }

    internal fun selectSeriesEpisodeCandidates(
        providerEpisodes: List<NetworkEpisode>,
        detailPageEpisodes: List<NetworkEpisode>,
        searchPreviewEpisodes: List<NetworkEpisode>,
        nativeProvider: Boolean
    ): List<NetworkEpisode> = if (providerEpisodes.isNotEmpty()) {
        providerEpisodes
    } else if (nativeProvider) {
        searchPreviewEpisodes
    } else {
        detailPageEpisodes + searchPreviewEpisodes
    }

    /** The album API can return one navigation row while search supplies exact video pages. */
    internal fun selectIqiyiEpisodeCandidates(
        site: NetworkSite,
        video: NetworkVideo,
        providerEpisodes: List<NetworkEpisode>
    ): List<NetworkEpisode> {
        val preview = video.episodes
        val exactAlbumVideos = preview.isNotEmpty() && preview.all { episode ->
            episode.id.startsWith("${video.id}:") &&
                isOfficialSitePage(site, episode.pageUrl) &&
                episode.pageUrl.contains("/v_")
        }
        return if (exactAlbumVideos && preview.size > providerEpisodes.size) {
            preview.sortedWith(compareBy { episode ->
                Regex("第\\s*(\\d{1,3})\\s*[集期]").find(episode.title)
                    ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE
            })
        } else providerEpisodes
    }

    private fun fetchEpisodePages(site: NetworkSite, video: NetworkVideo): List<NetworkDetail> {
        return collectEpisodePages(site, video) { url -> runCatching { fetchDocument(url) }.onFailure { NetworkDiagnostics.warn("NetworkEpisodePage", "${site.id} $url", it) }.getOrNull() }
    }

    internal fun collectEpisodePages(
        site: NetworkSite,
        video: NetworkVideo,
        loadPage: (String) -> org.jsoup.nodes.Document?
    ): List<NetworkDetail> {
        val rootHost = registrableHost(site.homepage)
        val pending = ArrayDeque<String>().apply { add(video.url) }
        val visited = linkedSetOf<String>()
        val details = mutableListOf<NetworkDetail>()
        // Providers commonly put the rest of a season behind "more", "expand" or
        // "all episodes" pages. Follow only same-provider HTTPS links, with a hard
        // page limit so broken pagination cannot create an unbounded crawl.
        while (pending.isNotEmpty() && visited.size < MAX_EPISODE_PAGES) {
            val pageUrl = pending.removeFirst().substringBefore('#')
            if (!isSitePage(pageUrl, rootHost) || !visited.add(pageUrl)) continue
            val document = loadPage(pageUrl) ?: continue
            details += parseDetail(site, video, document)
            episodeExpansionUrls(site, pageUrl, document).forEach { target ->
                if (target !in visited && target !in pending) pending.add(target)
            }
        }
        return details
    }

    internal fun episodeExpansionUrls(site: NetworkSite, pageUrl: String, document: org.jsoup.nodes.Document): List<String> {
        val rootHost = registrableHost(site.homepage)
        val navigationPattern = Regex("more|expand|show[-_ ]?all|all[-_ ]?episodes|pagination|load[-_ ]?more|next[-_ ]?page|\\u66f4\\u591a|\\u5c55\\u5f00|\\u67e5\\u770b\\u5168\\u90e8|\\u5168\\u90e8|\\u5168\\u96c6|\\u5168\\u90e8\\u5267\\u96c6|\\u4e0b\\u4e00\\u9875|\\u4e0b\\u9875", RegexOption.IGNORE_CASE)
        return document.select("a[href], [data-href], [data-url], [data-link]").asSequence()
            .filter { element ->
                val label = listOf(element.text(), element.attr("title"), element.attr("aria-label"), element.attr("class"), element.attr("id"))
                    .joinToString(" ")
                navigationPattern.containsMatchIn(label)
            }
            .mapNotNull { element ->
                val raw = sequenceOf("href", "data-href", "data-url", "data-link")
                    .map { element.attr(it).trim() }
                    .firstOrNull { it.isNotBlank() && !it.startsWith("javascript:", true) && it != "#" }
                    ?: Regex("https?://[^\\s'\\\"<>]+|/[^\\s'\\\"<>]+").find(element.attr("onclick"))?.value
                    ?: return@mapNotNull null
                runCatching { URI(pageUrl).resolve(raw).toString().substringBefore('#') }.getOrNull()
            }
            .filter { target -> target != pageUrl && isSitePage(target, rootHost) && !isRestricted("", target) }
            .distinct()
            .take(MAX_EXPANSION_LINKS)
            .toList()
    }

    internal fun mergeEpisodes(candidates: List<NetworkEpisode>): List<NetworkEpisode> {
        val found = linkedMapOf<String, NetworkEpisode>()
        candidates.forEach { episode ->
            val title = episode.title.trim()
            val url = episode.pageUrl.trim()
            if (title.isBlank() || isNavigationText(title) || isLoginOrDownload(title, url)) return@forEach
            if (!isDirectMedia(url) && !url.startsWith("https://", true)) return@forEach
            found.putIfAbsent(url.substringBefore('#'), episode.copy(title = title, pageUrl = url.substringBefore('#')))
        }
        return found.values.toList()
    }

    fun isOfficialSitePage(site: NetworkSite, url: String): Boolean = isSitePage(url, registrableHost(site.homepage))

    internal fun isOfficialSearchVideoPage(site: NetworkSite, url: String): Boolean {
        if (!isOfficialSitePage(site, url)) return false
        val path = runCatching { URI(url).rawPath.orEmpty() }.getOrDefault("")
        return when (site.id.lowercase()) {
            "youku" -> path.startsWith("/v_show/") || path.startsWith("/show_page/")
            "iqiyi" -> Regex("/(?:a|v|w)_[A-Za-z0-9]+\\.html$").containsMatchIn(path)
            "tencent" -> path.startsWith("/x/cover/") || path.startsWith("/x/page/") || path.startsWith("/video/")
            "mango" -> Regex("/b/\\d+/\\d+").containsMatchIn(path)
            "bilibili" -> Regex("/video/BV[0-9A-Za-z]+").containsMatchIn(path) ||
                Regex("/bangumi/play/(?:ss|ep)\\d+").containsMatchIn(path)
            else -> false
        }
    }

    internal fun parseDetail(site: NetworkSite, video: NetworkVideo, document: org.jsoup.nodes.Document): NetworkDetail {
        val rules = NetworkSiteAdapters.forSite(site.id)
        val detailTitle = document.selectFirst(rules.detailTitleSelectors)?.text()?.trim().orEmpty().ifBlank { video.title }
        val description = document.selectFirst(rules.descriptionSelectors)?.let { element ->
            if (element.tagName() == "meta") element.attr("content").trim() else element.text().trim()
        }.orEmpty().ifBlank { video.description }
        val rootHost = registrableHost(site.homepage)
        val episodes = linkedMapOf<String, NetworkEpisode>()
        document.select(rules.episodeSelectors).forEachIndexed { index, anchor ->
            val href = anchor.absUrl("href").substringBefore('#')
            val label = sequenceOf(anchor.attr("title"), anchor.attr("aria-label"), anchor.selectFirst(rules.episodeTitleSelectors)?.text().orEmpty(), anchor.text())
                .map(String::trim).firstOrNull { it.isNotBlank() && !isNavigationText(it) && !isLoginOrDownload(it, href) }.orEmpty()
            if (label.isNotBlank() && (isDirectMedia(href) || isSitePage(href, rootHost)) && !href.endsWith("#")) {
                val key = href.substringBefore('?')
                val markers = anchor.parents().take(3).joinToString(" ") { it.className() + " " + it.attr("data-pay") + " " + it.attr("data-vip") }
                episodes.putIfAbsent(key, NetworkEpisode(key, label.take(120), href, isVipRequired("$label $markers")))
            }
            if (episodes.size >= 300) return@forEachIndexed
        }
        document.select("script").forEach { script ->
            val type = script.attr("type").lowercase()
            val id = script.id().lowercase()
            val data = script.data().ifBlank { script.html() }
            if (type.contains("json") || id.contains("initial") || id.contains("state") || id.contains("data") || id.contains("next") || id.contains("nuxt") || data.contains("__INITIAL_DATA__") || data.contains("__INITIAL_STATE__")) {
                val payloads = jsonPayloads(data)
                payloads.forEach { payload ->
                    runCatching { collectEpisodeJson(JSONObject(payload), site, document.location(), rootHost, episodes, video.episodeCollectionId) }
                    runCatching { collectEpisodeJson(JSONArray(payload), site, document.location(), rootHost, episodes, video.episodeCollectionId) }
                }
            }
        }
        if (episodes.isEmpty()) {
            val media = extractPublicMedia(site, document)
            if (media.isNotBlank()) episodes[media] = NetworkEpisode(media, detailTitle.ifBlank { "\u6b63\u7247" }, media)
        }
        val list = episodes.values.toList()
        val groups = if (list.isEmpty()) emptyList() else listOf(NetworkEpisodeGroup("\u64ad\u653e\u5217\u8868", list))
        return NetworkDetail(video.copy(title = detailTitle, description = description), description, groups)
    }

    private fun collectEpisodeJson(value: Any, site: NetworkSite, pageUrl: String, rootHost: String, out: LinkedHashMap<String, NetworkEpisode>, expectedCollectionId: String = "") {
        when (value) {
            is JSONArray -> for (index in 0 until value.length()) runCatching { collectEpisodeJson(value.get(index), site, pageUrl, rootHost, out, expectedCollectionId) }
            is JSONObject -> {
                val title = sequenceOf("part", "episode_name", "episodeName", "title", "name")
                    .map { value.optString(it).trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
                val type = value.optString("@type")
                val youkuEpisodeId = value.optString("action_value").takeIf {
                    site.id == "youku" && value.optInt("stage", 0) > 0 &&
                        value.optString("action_type") == "JUMP_TO_VIDEO" && it.startsWith("X")
                }.orEmpty()
                val isMangoEpisode = site.id == "mango" && value.optString("partId").isNotBlank() && value.optString("clipId").isNotBlank() &&
                    (expectedCollectionId.isBlank() || value.optString("clipId") == expectedCollectionId)
                val isEpisode = youkuEpisodeId.isNotBlank() || isMangoEpisode || type.contains("Episode", true) || listOf("episode", "episode_id", "episodeId", "ep_id", "cid", "page", "partId", "videoIndex")
                    .any { value.has(it) }
                val rawUrl = sequenceOf("url", "link", "href", "web_url", "page_url", "play_url", "playUrl", "action_value")
                    .map { value.optString(it) }.firstOrNull(String::isNotBlank).orEmpty()
                var target = if (rawUrl.isNotBlank()) resolveUrl(pageUrl, rawUrl) else ""
                if (youkuEpisodeId.isNotBlank()) target = "https://v.youku.com/v_show/id_$youkuEpisodeId.html"
                if (isMangoEpisode) target = "https://www.mgtv.com/b/${value.optString("clipId")}/${value.optString("partId")}.html"
                if (site.id == "bilibili" && target.isBlank() && isEpisode && value.has("page")) {
                    val pageNumber = value.optInt("page", 0)
                    val bvid = Regex("BV[0-9A-Za-z]+").find(pageUrl)?.value
                    if (pageNumber > 0 && bvid != null) target = "https://www.bilibili.com/video/$bvid/?p=$pageNumber"
                }
                if (isEpisode && title.isNotBlank() && target.isNotBlank() && !isLoginOrDownload(title, target) &&
                    (isDirectMedia(target) || isSitePage(target, rootHost))) {
                    val key = target.substringBefore('?')
                    out.putIfAbsent(key, NetworkEpisode(key, title.take(120), target, isVipJson(value) || isVipRequired(title)))
                }
                value.keys().forEach { key ->
                    val child = value.opt(key)
                    if (child is JSONObject || child is JSONArray) runCatching { collectEpisodeJson(child!!, site, pageUrl, rootHost, out, expectedCollectionId) }
                }
            }
        }
    }

    fun resolvePublicMedia(video: NetworkVideo, @Suppress("UNUSED_PARAMETER") site: NetworkSite): NetworkVideo {
        val document = fetchDocument(video.url)
        if (isRestricted("", document.location())) return video
        val media = extractPublicMedia(site, document)
        // Accept only media URLs returned by the selected site's own metadata.
        return if (media.startsWith("https://") && isDirectMedia(media) && !isRestricted("", media)) video.copy(mediaUrl = media) else video
    }

    fun resolveEpisodeMedia(site: NetworkSite, episode: NetworkEpisode): String {
        return resolveEpisodeMediaResult(site, episode).mediaUrl
    }

    internal fun resolveEpisodeMediaResult(site: NetworkSite, episode: NetworkEpisode): EpisodeMediaResolution {
        return resolvePublicEpisodeMedia(site, episode)
    }

    /** Probe provider media for acceptance without launching a player. */
    internal fun resolveEpisodeMediaProbeResult(site: NetworkSite, episode: NetworkEpisode): EpisodeMediaResolution =
        resolvePublicEpisodeMedia(site, episode)

    private fun resolvePublicEpisodeMedia(site: NetworkSite, episode: NetworkEpisode): EpisodeMediaResolution {
        if (isDirectMedia(episode.pageUrl)) return EpisodeMediaResolution(mediaUrl = episode.pageUrl)
        if (!episode.pageUrl.startsWith("https://", true)) return EpisodeMediaResolution()
        if (site.id == "bilibili") {
            val tracks = NetworkSiteSearchAdapters.resolveBilibiliPublicTracks(episode)
            if (isPublicDirectMedia(tracks.videoUrl)) {
                return EpisodeMediaResolution(mediaUrl = tracks.videoUrl, audioUrl = tracks.audioUrl)
            }
            if (NetworkSiteSearchAdapters.isBilibiliDashTrack(tracks.videoUrl) &&
                NetworkSiteSearchAdapters.isBilibiliDashTrack(tracks.audioUrl)) {
                return EpisodeMediaResolution(mediaUrl = tracks.videoUrl, audioUrl = tracks.audioUrl)
            }
        }
        val document = if (site.id == "youku") {
            NetworkSiteSearchAdapters.fetchYoukuPublicEpisodeDocument(episode.pageUrl)
        } else {
            runCatching { fetchDocument(episode.pageUrl) }.getOrNull()
        } ?: return EpisodeMediaResolution()
        NetworkAccessMetadata.restriction(document).takeIf(String::isNotBlank)?.let {
            return EpisodeMediaResolution(accessRestriction = it)
        }
        if (isRestricted("", document.location())) {
            return EpisodeMediaResolution(accessRestriction = "所选剧集页面要求登录或跳转到受限页面，无法作为公开媒体播放。")
        }
        val embedded = extractPublicMedia(site, document)
        if (embedded.isNotBlank()) {
            return EpisodeMediaResolution(mediaUrl = embedded.takeIf { isDirectMedia(it) && !isRestricted("", it) }.orEmpty())
        }
        if (site.id == "youku") {
            val result = NetworkSiteSearchAdapters.resolveYoukuPublicMediaResult(episode.pageUrl, document)
            return EpisodeMediaResolution(
                mediaUrl = result.mediaUrl.takeIf { isDirectMedia(it) && !isRestricted("", it) }.orEmpty(),
                accessRestriction = result.accessRestriction
            )
        }
        if (site.id == "tencent") {
            val result = NetworkSiteSearchAdapters.resolveTencentPublicMediaResult(episode)
            return EpisodeMediaResolution(
                mediaUrl = result.mediaUrl.takeIf { isDirectMedia(it) && !isRestricted("", it) }.orEmpty(),
                accessRestriction = result.accessRestriction
            )
        }
        val providerMedia = NetworkSiteSearchAdapters.resolvePublicMedia(site, episode, document)
        return EpisodeMediaResolution(mediaUrl = providerMedia.takeIf { isDirectMedia(it) && !isRestricted("", it) }.orEmpty())
    }

    internal fun isPublicDirectMedia(url: String): Boolean = isDirectMedia(url) && !isRestricted("", url)

    internal fun extractPublicMedia(site: NetworkSite, document: org.jsoup.nodes.Document): String {
        val rules = NetworkSiteAdapters.forSite(site.id)
        val fromElements = document.select(rules.mediaSelectors).asSequence().mapNotNull { element ->
            when (element.tagName()) {
                "meta" -> element.absUrl("content")
                else -> element.absUrl("src").ifBlank { element.absUrl("href") }
            }.takeIf(::isDirectMedia)
        }.firstOrNull().orEmpty()
        return fromElements.ifBlank { findStructuredMedia(document) }
            .ifBlank { findInlineMedia(document) }
    }

    /**
     * Some official episode pages place a public HLS/DASH/MP4 URL in a JS
     * assignment instead of hydration JSON. Read only explicit HTTPS media
     * URLs from the already-fetched official page; this does not call private
     * playback APIs or synthesize authorization/signature parameters.
     */
    internal fun findInlineMedia(document: org.jsoup.nodes.Document): String {
        val source = buildString {
            document.select("script").forEach { append(it.data()).append('\n').append(it.html()).append('\n') }
            append(document.html())
        }.replace("\\/", "/")
            .replace("\\u0026", "&", ignoreCase = true)
            .replace("\\u003a", ":", ignoreCase = true)
            .replace("\\u002f", "/", ignoreCase = true)
            .replace("&amp;", "&", ignoreCase = true)
        val mediaFieldPattern = Regex(
            """[\"']?(?:src|contentUrl|content_url|videoUrl|video_url|playUrl|play_url|hlsUrl|hls_url|m3u8Url|m3u8_url|mpdUrl|mpd_url)[\"']?\s*[:=]\s*[\"'](https://[^\"'<>\s\\]+)[\"']""",
            RegexOption.IGNORE_CASE
        )
        return mediaFieldPattern.findAll(source).asSequence()
            .map { it.groupValues[1].trimEnd(',', ';', ')', ']', '}', '.') }
            .firstOrNull { candidate ->
                isDirectMedia(candidate) && !isRestricted("", candidate) &&
                    runCatching { URI(candidate).host?.isNotBlank() == true }.getOrDefault(false)
            }.orEmpty()
    }

    internal fun findStructuredMedia(document: org.jsoup.nodes.Document): String =
        document.select("script").asSequence().flatMap { script ->
            val type = script.attr("type").lowercase()
            val id = script.id().lowercase()
            val data = script.data().ifBlank { script.html() }.trim()
            if (type.contains("json") || id.contains("initial") || id.contains("state") || id.contains("data") || id.contains("next") || id.contains("nuxt") || data.contains("__INITIAL_DATA__")) {
                jsonPayloads(data).asSequence()
            } else emptySequence()
        }.mapNotNull { payload ->
            runCatching { structuredMedia(JSONObject(payload)) }.getOrNull()
                ?: runCatching { structuredMedia(JSONArray(payload)) }.getOrNull()
        }.firstOrNull(String::isNotBlank).orEmpty()

    /** Extract JSON bodies from plain JSON scripts and common framework hydration assignments. */
    private fun jsonPayloads(raw: String): List<String> {
        val text = raw.trim().removePrefix("<!--").removeSuffix("-->").trim()
        val candidates = linkedSetOf<String>()
        if (text.startsWith("{") || text.startsWith("[")) candidates += text
        // Frameworks commonly emit `window.__INITIAL_STATE__ = {...};`.
        val start = text.indexOfFirst { it == '{' || it == '[' }
        if (start >= 0) {
            val open = text[start]
            val close = if (open == '{') '}' else ']'
            var depth = 0
            var quoted = false
            var escaped = false
            for (index in start until text.length) {
                val ch = text[index]
                if (quoted) {
                    if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') quoted = false
                } else when (ch) {
                    '"' -> quoted = true
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) { candidates += text.substring(start, index + 1); break }
                    }
                }
            }
        }
        return candidates.toList()
    }

    private fun structuredMedia(value: Any): String = when (value) {
        is JSONArray -> (0 until value.length()).asSequence().mapNotNull { index -> runCatching { structuredMedia(value.get(index)) }.getOrNull() }
            .firstOrNull(String::isNotBlank).orEmpty()
        is JSONObject -> {
            val type = value.optString("@type")
            val contentUrl = sequenceOf("contentUrl", "content_url", "videoUrl", "video_url", "playUrl", "play_url", "src", "url")
                .map { absolute(value.optString(it)) }.firstOrNull(::isDirectMedia).orEmpty()
            val mediaFields = listOf("contentUrl", "content_url", "videoUrl", "video_url", "playUrl", "play_url", "src")
            val explicitlyVideo = type.contains("Video", ignoreCase = true) || mediaFields.any { value.has(it) }
            if (explicitlyVideo && isDirectMedia(contentUrl)) contentUrl
            else value.keys().asSequence().mapNotNull { key ->
                val child = value.opt(key)
                if (child is JSONObject || child is JSONArray) runCatching { structuredMedia(child!!) }.getOrNull() else null
            }.firstOrNull(String::isNotBlank).orEmpty()
        }
        else -> ""
    }

    private fun collectJson(value: Any, rootHost: String, baseUrl: String, found: LinkedHashMap<String, NetworkVideo>) {
        when (value) {
            is JSONArray -> for (i in 0 until value.length()) runCatching { collectJson(value.get(i), rootHost, baseUrl, found) }
            is JSONObject -> {
                val type = value.optString("@type")
                val title = sequenceOf("name", "title", "long_title", "show_name", "video_title")
                    .map { value.optString(it).trim() }.firstOrNull { it.length >= 2 }.orEmpty()
                val url = sequenceOf("url", "link", "href", "web_url", "page_url")
                    .map { resolveUrl(baseUrl, value.optString(it)) }.firstOrNull { it.isNotBlank() }.orEmpty()
                val hasVideoShape = type.contains("Video", true) || value.has("thumbnailUrl") || value.has("cover") ||
                    value.has("pic") || value.has("poster") || value.has("video_id") || value.has("aid") ||
                    url.contains("/video/", true) || url.contains("/watch/", true) || url.contains("/play/", true) || url.contains("/detail/", true)
                if (title.length >= 2 && url.isNotBlank() && !isRestricted(title, url) && isSitePage(url, rootHost) && hasVideoShape) {
                    val rawImage = sequenceOf("image", "thumbnailUrl", "thumbnail", "cover", "pic", "poster")
                        .mapNotNull { key -> value.opt(key) }.firstOrNull()
                    val image = when (val raw = rawImage) {
                        is JSONArray -> raw.optString(0)
                        is JSONObject -> raw.optString("url")
                        else -> raw?.toString().orEmpty()
                    }
                    val key = url.substringBefore('?')
                    found.putIfAbsent(key, NetworkVideo(key, title.take(160), url, resolveUrl(baseUrl, image), value.optString("description")))
                }
                value.keys().forEach { key ->
                    val child = value.opt(key)
                    if (child is JSONObject || child is JSONArray) runCatching { collectJson(child!!, rootHost, baseUrl, found) }
                }
            }
        }
    }

    private fun absolute(value: String): String = runCatching { URI(value.trim()).toString() }.getOrDefault("")
    private fun resolveUrl(baseUrl: String, value: String): String {
        if (value.isBlank()) return ""
        return runCatching {
        val uri = URI(value.trim())
        URI(baseUrl).resolve(uri).toString()
        }.getOrDefault("")
    }
    private fun registrableHost(value: String): String {
        val host = runCatching { URI(value).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
        val parts = host.split('.').filter(String::isNotBlank)
        return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host
    }
    private fun isSitePage(url: String, rootHost: String): Boolean {
        if (!url.startsWith("https://", true)) return false
        val host = runCatching { URI(url).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
        return host == rootHost || host.endsWith(".$rootHost")
    }
    private fun isDirectMedia(url: String): Boolean {
        if (!url.startsWith("https://", true)) return false
        val clean = url.substringBefore('?').lowercase()
        return listOf(".mp4", ".m4v", ".webm", ".mkv", ".mov", ".avi", ".mpg", ".mpeg", ".ts", ".3gp", ".ogv", ".m3u8", ".mpd")
            .any(clean::endsWith)
    }
    private fun isRestricted(titleOrText: String, url: String): Boolean {
        return isLoginOrDownload(titleOrText, url)
    }
    private fun isLoginOrDownload(titleOrText: String, url: String): Boolean {
        val combined = "$titleOrText $url".lowercase()
        return listOf(
            "login", "signin", "sign-in", "passport", "download app", "app download",
            "\u767b\u5f55", "\u767b\u5f55\u89c2\u770b", "\u8bf7\u767b\u5f55", "\u4f1a\u5458\u767b\u5f55",
            "\u4e0b\u8f7dapp", "\u4e0b\u8f7d\u5ba2\u6237\u7aef"
        ).any(combined::contains)
    }
    fun isVipRequired(value: String): Boolean {
        return NetworkAccessMetadata.requiresVip(value)
    }
    private fun isVipJson(value: JSONObject): Boolean {
        return NetworkAccessMetadata.hasExplicitVipFlag(value)
    }
    private fun isNavigationText(value: String): Boolean {
        val text = value.trim().lowercase()
        if (text.length > 90) return true
        if (text in setOf("\u9996\u9875", "\u767b\u5f55", "\u6ce8\u518c", "\u4e0b\u8f7d", "\u5ba2\u6237\u7aef", "\u4f1a\u5458", "vip", "\u9996\u9875\u63a8\u8350", "\u66f4\u591a", "\u66f4\u591a\u5267\u96c6", "\u5c55\u5f00", "\u5c55\u5f00\u5168\u90e8", "\u5168\u90e8", "\u5168\u90e8\u5267\u96c6", "\u5168\u96c6", "\u4e0b\u4e00\u9875", "\u4e0b\u9875")) return true
        return text.startsWith("\u67e5\u770b\u5168\u90e8") || text.startsWith("\u66f4\u591a") ||
            text.startsWith("\u5c55\u5f00") || text.matches(Regex("(?:all|more|expand|next|previous|prev)(?:\\s+(?:episodes?|pages?|seasons?))?", RegexOption.IGNORE_CASE))
    }

    private const val MAX_EPISODE_PAGES = 30
    private const val MAX_EXPANSION_LINKS = 40
}
