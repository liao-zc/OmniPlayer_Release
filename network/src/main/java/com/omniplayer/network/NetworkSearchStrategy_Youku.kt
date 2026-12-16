package com.omniplayer.network

import com.omniplayer.network.NetworkSiteSearchAdapters.clean
import com.omniplayer.network.NetworkSiteSearchAdapters.firstText
import com.omniplayer.network.NetworkSiteSearchAdapters.https
import com.omniplayer.network.NetworkSiteSearchAdapters.isPublicPlaybackUrl
import com.omniplayer.network.NetworkSiteSearchAdapters.isVipEpisode
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkVideo
import org.json.JSONArray
import org.json.JSONObject

/** Owns Youku search requests, provider filtering, page metadata, episode and public-media rules. */
internal object NetworkSearchStrategy_Youku {
    /** Single source of truth for this site's public search, episode and public-media rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes,
        publicMedia = ::resolvePublicMedia
    )

    /** This site's DOM rules; shared by HTML search and detail parsing. */
    internal val siteRules = NetworkSiteRules(
        searchCards = ".yk-col4, .v_link, .video-item, .search-list li, [class*=video-card], article",
        titleSelectors = ".title, .video-title, [class*=title], h2, img[alt], a[title]",
        posterSelectors = ".p-thumb img, .video-cover img, img[data-src], img[src]",
        detailTitleSelectors = ".title, .video-title, h1, [class*=title]",
        episodeSelectors = ".anthology-content a[href], .episode-list a[href], .episode-item a[href], $NETWORK_COMMON_EPISODE_SELECTORS",
        mediaSelectors = "video[src], video source[src], .yk-player video[src], $NETWORK_COMMON_MEDIA_SELECTORS"
    )

    /** Details, hydration JSON and public media rules owned by Youku. */
    internal val detailPolicy = object : NetworkSiteDetailPolicy {
        override fun isSearchVideoPath(path: String): Boolean =
            path.startsWith("/v_show/") || path.startsWith("/show_page/")

        override fun isSiteEpisodeJson(value: JSONObject, expectedCollectionId: String): Boolean =
            youkuEpisodeId(value) != null

        override fun episodeTargetOverride(
            value: JSONObject,
            pageUrl: String,
            expectedCollectionId: String,
            currentTarget: String,
            isEpisode: Boolean
        ): String? = youkuEpisodeId(value)?.let { "https://v.youku.com/v_show/id_$it.html" }

        override fun loadEpisodeDocument(pageUrl: String): org.jsoup.nodes.Document? =
            fetchYoukuPublicEpisodeDocument(pageUrl)

        override fun resolveProviderMedia(
            episode: NetworkEpisode,
            pageUrl: String,
            document: org.jsoup.nodes.Document
        ): NetworkSiteSearchAdapters.PublicMediaResolution = resolveYoukuPublicMediaResult(pageUrl, document)

        override fun logEpisodeHydration(
            video: NetworkVideo,
            providerEpisodes: List<NetworkEpisode>,
            pageEpisodes: List<NetworkEpisode>
        ) {
            NetworkDiagnostics.info(
                "NetworkEpisodeHydration",
                "source=${video.url} id=${video.episodeCollectionId} api=${providerEpisodes.size} pages=${pageEpisodes.size} preview=${video.episodes.size}"
            )
        }
    }

    private fun youkuEpisodeId(value: JSONObject): String? = value.optString("action_value").takeIf {
        value.optInt("stage", 0) > 0 &&
            value.optString("action_type") == "JUMP_TO_VIDEO" && it.startsWith("X")
    }

    private const val agent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    private const val youkuPageAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36"

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup = fetchYoukuEpisodeLookup(video)

    /** Youku's current homepage is server rendered and links series cards through /video?s=<showId>. */
    fun recommendationPage(): NetworkSiteSearchAdapters.SearchPage = runCatching {
        val document = NetworkHttp.connect("https://www.youku.com/")
            .userAgent(youkuPageAgent)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .timeout(20_000)
            .followRedirects(true)
            .get()
        val recommendations = parseYoukuHomepageRecommendations(document)
        NetworkDiagnostics.info(
            "NetworkSearchYouku",
            "homepage title='${document.title()}' anchors=${document.select("a[href]").size} " +
                "seriesLinks=${document.select("a[href*=/video?s=]").size} recommendations=${recommendations.size}"
        )
        NetworkSiteSearchAdapters.SearchPage(recommendations)
    }.onFailure {
        NetworkDiagnostics.warn("NetworkSearchYouku", "official homepage recommendations failed", it)
    }.getOrDefault(NetworkSiteSearchAdapters.SearchPage())

    internal fun parseYoukuHomepageRecommendations(document: org.jsoup.nodes.Document): List<NetworkVideo> {
        val seen = linkedSetOf<String>()
        return document.select("a[href]").mapNotNull { anchor ->
            val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
            val uri = runCatching { java.net.URI(if (href.startsWith("//")) "https:$href" else href) }.getOrNull()
                ?: return@mapNotNull null
            val host = uri.host.orEmpty().lowercase()
            if (host != "v.youku.com" && host != "www.youku.com") return@mapNotNull null
            if (uri.rawPath != "/video") return@mapNotNull null
            val showId = uri.rawQuery.orEmpty().split('&')
                .firstOrNull { it.substringBefore('=') == "s" }
                ?.substringAfter('=', "")
                ?.let { runCatching { java.net.URLDecoder.decode(it, Charsets.UTF_8.name()) }.getOrDefault(it) }
                ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{8,}")) }
                ?: return@mapNotNull null
            if (!seen.add(showId)) return@mapNotNull null

            val image = anchor.selectFirst("img")
            val card = anchor.parents().firstOrNull { parent ->
                parent.selectFirst("img") != null && parent.text().trim().length >= 2
            }
            val title = clean(
                anchor.attr("title").ifBlank {
                    anchor.attr("aria-label").ifBlank {
                        anchor.selectFirst("[class*=title], [class*=name]")?.text().orEmpty()
                            .ifBlank { image?.attr("alt").orEmpty().ifBlank { card?.text().orEmpty() } }
                    }
                }
            )
            if (title.isBlank() || title.trim().lowercase() in setOf("首页", "登录", "下载", "会员", "更多", "播放") ||
                title.matches(Regex("^(?:ad|advertisement|广告)(?:[:：\\s].*)?$", RegexOption.IGNORE_CASE))) {
                return@mapNotNull null
            }
            val poster = listOf("src", "data-src", "data-original", "src2")
                .firstNotNullOfOrNull { key -> image?.attr(key)?.takeIf(String::isNotBlank) }
                .orEmpty()
            NetworkVideo(
                id = "youku:$showId",
                title = title.take(120),
                url = "https://www.youku.com/show_page/id_$showId.html",
                poster = poster,
                siteId = "youku",
                episodeCollectionId = showId,
                isOfficialCollection = true
            )
        }.take(120)
    }

    internal fun normalizeHomepageRecommendation(video: NetworkVideo): NetworkVideo? = runCatching {
        val uri = java.net.URI(video.url)
        val host = uri.host.orEmpty().lowercase()
        if (host != "v.youku.com" && host != "www.youku.com") return null
        if (uri.rawPath != "/video") return null
        val showId = uri.rawQuery.orEmpty().split('&')
            .firstOrNull { it.substringBefore('=') == "s" }
            ?.substringAfter('=', "")
            ?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8.name()) }
            ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{8,}")) }
            ?: return null
        video.copy(
            id = "youku:$showId",
            url = "https://www.youku.com/show_page/id_$showId.html",
            siteId = "youku",
            episodeCollectionId = showId,
            isOfficialCollection = true
        )
    }.getOrNull()

    fun resolvePublicMedia(
        episode: NetworkEpisode,
        document: org.jsoup.nodes.Document?
    ): String = document?.let { resolveYoukuPublicMedia(episode.pageUrl, it) }.orEmpty()

    internal fun searchApiUrl(query: String, page: Int = 1): String =
        "https://search.youku.com/api/search?keyword=${NetworkSiteSearchAdapters.encodeQuery(query)}&pg=${page.coerceAtLeast(1)}&pageNo=${page.coerceAtLeast(1)}"

    fun searchPage(query: String, page: Int): NetworkSiteSearchAdapters.SearchPage {
        val encoded = NetworkSiteSearchAdapters.encodeQuery(query)
        val searchUrl = "https://so.youku.com/search_video/q_$encoded?page=${page.coerceAtLeast(1)}"
        val searchPayload = NetworkSiteSearchAdapters.getJson(searchApiUrl(query, page), searchUrl)
        val cards = searchPayload.optJSONArray("pageComponentList")
        val ownedCardCount = (0 until (cards?.length() ?: 0)).count { index ->
            cards?.optJSONObject(index)?.optJSONObject("commonData")?.optInt("isYouku", 0) == 1
        }
        val apiResults = NetworkSiteSearchAdapters.selectProviderSearchResults("youku", parseYouku(searchPayload))
        NetworkDiagnostics.info("NetworkSearchYouku", "query=$query cards=${cards?.length() ?: 0} owned=$ownedCardCount parsed=${apiResults.size}")
        val apiHasNext = NetworkSiteSearchAdapters.hasNextSearchPage(searchPayload, page, cards?.length() ?: 0, 20)
        val normalizedQuery = clean(query).filterNot(Char::isWhitespace)
        val exactApiSeries = apiResults.any {
            clean(it.title).filterNot(Char::isWhitespace) == normalizedQuery && it.episodes.isNotEmpty()
        }
        if (exactApiSeries) return NetworkSiteSearchAdapters.SearchPage(apiResults, apiHasNext)

        // The official API can omit selectable episodes on variety/music cards.
        val htmlResults = sequenceOf(searchUrl, "https://www.youku.com/search_video/q_$encoded")
            .mapNotNull { url ->
                runCatching {
                    val document = NetworkHttp.connect(url)
                        .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36")
                        .header("Referer", "https://www.youku.com/")
                        .header("Accept-Language", "zh-CN,zh;q=0.9")
                        .timeout(20_000).followRedirects(true).get()
                    parseYoukuSearchFallback(document, url)
                }.onFailure {
                    NetworkDiagnostics.warn("NetworkSearchYouku", "official HTML search fallback failed for ${url.substringBefore('?')}", it)
                }.getOrNull()?.takeIf(List<NetworkVideo>::isNotEmpty)
            }.firstOrNull().orEmpty()
        // Prefer hydrated official search cards when API's same series card has
        // only a sparse or unrelated episode preview.
        val results = NetworkSiteSearchAdapters.selectProviderSearchResults("youku", htmlResults + apiResults)
        return NetworkSiteSearchAdapters.SearchPage(results, apiHasNext)
    }

    internal fun parseYouku(json: JSONObject): List<NetworkVideo> {
        val items = json.optJSONArray("pageComponentList") ?: return emptyList()
        return buildList {
            for (index in 0 until items.length()) {
                val common = items.optJSONObject(index)?.optJSONObject("commonData") ?: continue
                val component = items.optJSONObject(index)
                val showId = firstText(common, "showId", "realShowId")
                val videoId = firstText(common, "videoId", "video_id", "vid")
                val title = firstText(common.optJSONObject("titleDTO"), "displayName", "title", "text", "name")
                    .ifBlank { firstText(common, "title", "showName", "name") }
                if (title.isBlank() || (showId.isBlank() && videoId.isBlank())) continue
                val poster = common.optJSONObject("posterDTO")?.optString("vThumbUrl").orEmpty()
                    .ifBlank { common.optString("sourceImg") }
                val episodes = youkuEpisodes(component)
                val actionUrl = https(common.optJSONObject("leftButtonDTO")?.optJSONObject("action")?.optString("value").orEmpty())
                // Youku's federated search can point to an official episode hosted
                // by another supported provider. Keep that page's provider identity
                // so detail hydration and playback use the provider's own adapter.
                val crossProvider = NetworkCatalog.officialSiteForUrl(actionUrl)
                    ?.takeIf { it.id != "youku" }
                val detailUrl = actionUrl.takeIf { isYoukuPage(it) }
                    ?: episodes.firstOrNull { isYoukuPage(it.pageUrl) }?.pageUrl
                val youkuEpisodes = episodes.filter { isYoukuPage(it.pageUrl) }
                // A Youku-owned native action carries a show identity rather than
                // a browser URL. Resolve that ID through Youku's public show page.
                val isYoukuOwned = common.optInt("isYouku", 0) == 1
                val officialYoukuUrl = detailUrl ?: youkuEpisodes.firstOrNull()?.pageUrl
                    ?: when {
                        isYoukuOwned && showId.isNotBlank() -> "https://www.youku.com/show_page/id_$showId.html"
                        isYoukuOwned && videoId.isNotBlank() -> "https://v.youku.com/v_show/id_${videoId}.html"
                        crossProvider != null -> actionUrl
                        else -> null
                    }
                    ?: continue
                val vipOnly = NetworkAccessMetadata.hasExplicitVipFlag(common) ||
                    common.optJSONObject("posterDTO")?.optJSONObject("iconCorner")
                        ?.optString("tagText").orEmpty().contains("VIP", ignoreCase = true)
                val ownedEpisodes = if (vipOnly && youkuEpisodes.none(NetworkEpisode::accessClassified)) {
                    youkuEpisodes.map { it.copy(vipRequired = true, accessClassified = true) }
                } else youkuEpisodes
                val id = showId.ifBlank { videoId }
                val playbackSiteId = crossProvider?.id ?: "youku"
                val externalCollectionId = when (crossProvider?.id) {
                    "tencent" -> Regex("/x/cover/([^/?#]+)").find(actionUrl)?.groupValues?.getOrNull(1).orEmpty()
                    "mango" -> Regex("/b/(\\d+)/(\\d+)").find(actionUrl)?.groupValues?.getOrNull(1).orEmpty()
                    // An iQIYI /v_ URL identifies one episode, not its album.
                    // Leave collection empty so the iQIYI adapter can inspect that page.
                    else -> ""
                }
                val sortMetadata = NetworkSearchResultPolicy.metadata(common)
                val supplementary = NetworkSearchResultPolicy.isSupplementaryResult(common, title)
                add(NetworkVideo(
                    "$playbackSiteId:${externalCollectionId.ifBlank { id }}", clean(title), officialYoukuUrl, https(poster), common.optString("feature"),
                    episodeCount = if (supplementary) 0 else common.optInt("episodeTotal"),
                    episodes = if (supplementary || crossProvider != null) emptyList() else ownedEpisodes,
                    episodeCollectionId = when {
                        supplementary -> ""
                        crossProvider != null -> externalCollectionId
                        else -> common.optString("realShowId").ifBlank { showId.ifBlank { id } }
                    },
                    vipRequired = vipOnly, publishedAtMs = sortMetadata.publishedAtMs,
                    sizeBytes = sortMetadata.sizeBytes,
                    durationSeconds = NetworkSearchResultPolicy.parseDurationSeconds(common.opt("duration")),
                    isOfficialCollection = showId.isNotBlank() && !supplementary,
                    isSupplementary = supplementary,
                    siteId = playbackSiteId, searchSiteId = "youku"
                ))
            }
        }.distinctBy { it.url }
    }

    /** The search API previews only a few episodes. This public series result page hydrates
     * the complete list that is otherwise hidden behind the native “more” navigation row. */
    internal fun fetchYoukuEpisodes(video: NetworkVideo): List<NetworkEpisode> = fetchYoukuEpisodeLookup(video).episodes

    internal fun fetchYoukuEpisodeLookup(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup {
        if (!video.url.startsWith("https://v.youku.com/v_show/") &&
            !video.url.startsWith("https://www.youku.com/show_page/")) return NetworkSiteSearchAdapters.EpisodeLookup()
        val searchPreview = fetchYoukuSearchEpisodePreview(video)
        if (isCompleteYoukuEpisodeList(searchPreview, video.episodeCount)) {
            return NetworkSiteSearchAdapters.EpisodeLookup(searchPreview)
        }
        val archiveUrl = youkuArchiveUrl(video.episodeCollectionId)
        val archive = archiveUrl?.let {
            runCatching { fetchYoukuEpisodePage(video, youkuPageAgent, it) }
                .onFailure { logEpisodePageFailure("archive", it) }
                .getOrDefault(NetworkSiteSearchAdapters.EpisodeLookup())
        } ?: NetworkSiteSearchAdapters.EpisodeLookup()
        if (archive.accessRestriction.isNotBlank()) return archive
        if (isCompleteYoukuEpisodeList(archive.episodes, video.episodeCount)) return archive
        // The public detail endpoint intermittently returns an empty shell. A
        // successful partial response is kept while the next attempt uses the
        // other browser agent; never replace it with a smaller episode list.
        var best = mergeYoukuEpisodeLists(searchPreview, archive.episodes, video.episodeCount)
            .let { NetworkSiteSearchAdapters.EpisodeLookup(it, archive.accessRestriction) }
        val mobileShowUrl = youkuMobileShowUrl(video.episodeCollectionId)
        val mobileShow = mobileShowUrl.takeIf(String::isNotBlank)?.let { url ->
            runCatching { fetchYoukuEpisodePage(video, agent, url) }
                .onFailure { logEpisodePageFailure("mobile-show", it) }
                .getOrDefault(NetworkSiteSearchAdapters.EpisodeLookup())
        } ?: NetworkSiteSearchAdapters.EpisodeLookup()
        if (mobileShow.accessRestriction.isNotBlank()) return mobileShow
        if (isCompleteYoukuEpisodeList(mobileShow.episodes, video.episodeCount)) return mobileShow
        if (mobileShow.episodes.size > best.episodes.size) {
            best = NetworkSiteSearchAdapters.EpisodeLookup(
                mergeYoukuEpisodeLists(best.episodes, mobileShow.episodes, video.episodeCount)
            )
        }
        // The official archive and episode pages can redirect to a short anti-bot
        // shell with HTTP 200. The title-scoped official search preview is useful
        // in that case. The mobile show page is a separate official source checked above.
        if (searchPreview.isNotEmpty() && archive.episodes.isEmpty() && mobileShow.episodes.isEmpty()) return best
        for ((attempt, userAgent) in listOf(youkuPageAgent, agent, youkuPageAgent, agent).withIndex()) {
            val result = runCatching { fetchYoukuEpisodePage(video, userAgent) }
                .onFailure { logEpisodePageFailure("detail-${attempt + 1}", it) }
                .getOrDefault(NetworkSiteSearchAdapters.EpisodeLookup())
            if (result.accessRestriction.isNotBlank()) return result
            if (result.episodes.size > best.episodes.size) best = result
            if (isCompleteYoukuEpisodeList(best.episodes, video.episodeCount)) break
        }
        return best
    }

    /** Sparse numbered previews are not complete just because their row count matches bad metadata. */
    internal fun isCompleteYoukuEpisodeList(episodes: List<NetworkEpisode>, expectedCount: Int): Boolean {
        if (episodes.isEmpty() || expectedCount <= 0 || episodes.size < expectedCount) return false
        val numbers = episodes.mapNotNull { youkuEpisodeNumber(it.title) }.distinct().sorted()
        return numbers.isEmpty() || numbers.containsAll((1..expectedCount).toList())
    }

    private fun youkuEpisodeNumber(title: String): Int? =
        NetworkSiteSearchAdapters.episodeNumber(title)
            ?: Regex("(?:^|\\s)(\\d{1,3})$").find(title.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()

    /**
     * Variety search cards carry their playable clips under the official
     * EpisodesVariety (1052) component only when the query is title-scoped.
     * Fetch that public card and retain it only when its show identity matches.
     */
    internal fun fetchYoukuSearchEpisodePreview(video: NetworkVideo): List<NetworkEpisode> {
        if (video.title.isBlank() || video.episodeCollectionId.isBlank()) return emptyList()
        return runCatching {
            val payload = NetworkSiteSearchAdapters.getJson(
                searchApiUrl(video.title),
                "https://www.youku.com/"
            )
            parseYouku(payload).firstOrNull { result ->
                result.episodeCollectionId == video.episodeCollectionId
            }?.episodes.orEmpty()
        }.onFailure {
            NetworkDiagnostics.warn("NetworkEpisodeYoukuSearch", "title-scoped official episode lookup failed", it)
        }.getOrDefault(emptyList())
    }

    private fun logEpisodePageFailure(phase: String, error: Throwable) {
        val status = (error as? org.jsoup.HttpStatusException)?.statusCode
        val message = "$phase request failed status=${status ?: "unknown"} error=${error.javaClass.simpleName}"
        NetworkDiagnostics.warn("NetworkEpisodeYoukuPage", message)
    }

    private fun fetchYoukuEpisodePage(video: NetworkVideo, userAgent: String, pageUrl: String = video.url): NetworkSiteSearchAdapters.EpisodeLookup {
        val document = NetworkHttp.connect(pageUrl).userAgent(userAgent)
            .header("Referer", "https://www.youku.com/").timeout(20_000).followRedirects(true).get()
        val accessRestriction = NetworkAccessMetadata.restriction(document)
        if (accessRestriction.isNotBlank()) return NetworkSiteSearchAdapters.EpisodeLookup(accessRestriction = accessRestriction)
        val script = document.select("script").firstOrNull {
            it.data().contains("__INITIAL_DATA__") || it.html().contains("__INITIAL_DATA__")
        }
        val hydrationEpisodes = script?.let {
            parseYoukuEpisodeScript(it.data().ifBlank { it.html() }, video.title, video.episodeCollectionId, video.episodeCount)
        }.orEmpty()
        val pageEpisodes = runCatching {
            NetworkCatalog.parseDetail(NetworkSites.defaults.first { it.id == "youku" }, video, document).episodes
                .filter { isYoukuPage(it.pageUrl) }
        }.getOrDefault(emptyList())
        val parsed = mergeYoukuEpisodeLists(hydrationEpisodes, pageEpisodes, video.episodeCount)
        NetworkDiagnostics.info(
            "NetworkEpisodeYoukuPage",
            "url=${document.location()} title=${video.title} declared=${video.episodeCount} hydration=${hydrationEpisodes.size} page=${pageEpisodes.size} merged=${parsed.size}"
        )
        return NetworkSiteSearchAdapters.EpisodeLookup(parsed)
    }

    internal fun youkuArchiveUrl(collectionId: String): String = collectionId
        .takeIf { it.matches(Regex("[A-Za-z0-9]+")) }
        ?.let { "https://list.youku.com/show/id_$it.html" }
        .orEmpty()

    internal fun youkuMobileShowUrl(collectionId: String): String = collectionId
        .takeIf { it.matches(Regex("[A-Za-z0-9]+")) }
        ?.let { "https://m.youku.com/alipay_video/id_$it.html" }
        .orEmpty()

    internal fun mergeYoukuEpisodeLists(
        hydrationEpisodes: List<NetworkEpisode>,
        pageEpisodes: List<NetworkEpisode>,
        expectedCount: Int
    ): List<NetworkEpisode> {
        val hydrated = hydrationEpisodes.distinctBy { it.pageUrl.substringBefore('?') }
        val page = pageEpisodes.distinctBy { it.pageUrl.substringBefore('?') }
        if (expectedCount > 0) {
            hydrated.takeIf { it.size == expectedCount }?.let { return it }
            page.takeIf { it.size == expectedCount }?.let { return it }
        }
        return (hydrated + page).distinctBy { it.pageUrl.substringBefore('?') }
    }

    /** Youku serves player metadata only to its desktop web client on some episode pages. */
    internal fun fetchYoukuPublicEpisodeDocument(pageUrl: String): org.jsoup.nodes.Document? = runCatching {
        NetworkHttp.connect(pageUrl).userAgent(youkuPageAgent)
            .header("Referer", "https://www.youku.com/")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .timeout(15_000).followRedirects(true).get()
    }.getOrNull()

    /** Resolve only URLs explicitly returned by Youku's public UPS endpoint. If Youku
     * denies playback or returns encrypted/segmented metadata, leave it unresolved. */
    internal fun resolveYoukuPublicMedia(pageUrl: String, document: org.jsoup.nodes.Document): String {
        return resolveYoukuPublicMediaResult(pageUrl, document).mediaUrl
    }

    internal fun resolveYoukuPublicMediaResult(pageUrl: String, document: org.jsoup.nodes.Document): NetworkSiteSearchAdapters.PublicMediaResolution {
        if (!pageUrl.startsWith("https://v.youku.com/v_show/")) return NetworkSiteSearchAdapters.PublicMediaResolution()
        val html = document.html()
        val ckey = Regex("\\\"defaultCkey\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"").find(html)?.groupValues?.getOrNull(1).orEmpty()
        val videoId = Regex("\\\"videoId\\\"\\s*:\\s*\\\"(X[A-Za-z0-9+/=]+)\\\"").find(html)?.groupValues?.getOrNull(1)
            ?: Regex("[?&]vid=(X[A-Za-z0-9+/=]+)").find(pageUrl)?.groupValues?.getOrNull(1)
            ?: Regex("/v_show/id_(X[A-Za-z0-9+/=]+)\\.html").find(pageUrl)?.groupValues?.getOrNull(1)
            ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        if (ckey.isBlank()) return NetworkSiteSearchAdapters.PublicMediaResolution()
        val utid = Regex("\\\"utdid\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"").find(html)?.groupValues?.getOrNull(1).orEmpty()
        val parameters = listOf(
            "vid" to videoId,
            "ccode" to "0507",
            "client_ip" to "0.0.0.0",
            "utid" to utid,
            "client_ts" to (System.currentTimeMillis() / 1000).toString(),
            "ckey" to ckey
        ).joinToString("&") { (key, value) ->
            "${java.net.URLEncoder.encode(key, Charsets.UTF_8.name())}=${java.net.URLEncoder.encode(value, Charsets.UTF_8.name())}"
        }
        val response = runCatching {
            NetworkHttp.connect("https://ups.youku.com/ups/get.json?$parameters")
                .userAgent(youkuPageAgent).header("Referer", pageUrl).timeout(12_000)
                .ignoreContentType(true).execute().body()
        }.getOrNull() ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        val payload = runCatching { JSONObject(response) }.getOrNull() ?: return NetworkSiteSearchAdapters.PublicMediaResolution()
        return parseYoukuUpsResolution(payload)
    }

    internal fun parseYoukuUpsResolution(payload: JSONObject): NetworkSiteSearchAdapters.PublicMediaResolution {
        val error = payload.optJSONObject("data")?.optJSONObject("error")
        if (error != null && error.optInt("code", 0) == -6004) {
            return NetworkSiteSearchAdapters.PublicMediaResolution(accessRestriction = "\u8be5\u89c6\u9891\u88ab\u89c6\u9891\u7f51\u7ad9\u9650\u5236\u64ad\u653e")
        }
        return NetworkSiteSearchAdapters.PublicMediaResolution(mediaUrl = parseYoukuUpsMedia(payload))
    }

    internal fun parseYoukuUpsMedia(payload: JSONObject): String {
        val data = payload.optJSONObject("data") ?: return ""
        if (data.has("error")) return ""
        val streams = data.optJSONArray("stream") ?: return ""
        val urls = buildList {
            for (index in 0 until streams.length()) {
                val stream = streams.optJSONObject(index) ?: continue
                listOf("m3u8_url", "hls_url", "url").forEach { key ->
                    stream.optString(key).takeIf(::isPublicPlaybackUrl)?.let(::add)
                }
                val segments = stream.optJSONArray("segs") ?: continue
                if (segments.length() == 1) segments.optJSONObject(0)?.optString("cdn_url")
                    ?.takeIf(::isPublicPlaybackUrl)?.let(::add)
            }
        }
        return urls.firstOrNull().orEmpty()
    }

    internal fun parseYoukuEpisodeScript(
        text: String,
        showTitle: String,
        showId: String = "",
        expectedCount: Int = 0
    ): List<NetworkEpisode> {
        val marker = text.indexOf("__INITIAL_DATA__")
        val start = if (marker < 0) text.indexOfFirst { it == '{' || it == '[' }
            else (marker until text.length).firstOrNull { text[it] == '{' || text[it] == '[' } ?: -1
        if (start < 0) return emptyList()
        val payload = balancedJson(text, start) ?: return emptyList()
        return parseYoukuEpisodeHydration(JSONObject(payload), showTitle, showId, expectedCount)
    }

    internal fun parseYoukuEpisodeHydration(
        root: JSONObject,
        showTitle: String,
        showId: String = "",
        expectedCount: Int = 0
    ): List<NetworkEpisode> {
        val expected = clean(showTitle).filterNot(Char::isWhitespace)
        // Keep season/part words (e.g. 第一部 / 第三部) in the identity.
        // Trimming at "第" made all parts of the same show interchangeable.
        val showBase = expected
        if (expected.isBlank()) return emptyList()
        val detailShowId = root.optJSONObject("pageMap")?.optJSONObject("extra")?.optString("showId").orEmpty()
        if (showId.isNotBlank() && detailShowId.isNotBlank() && detailShowId != showId) return emptyList()
        fun belongsToShow(value: Any?): Boolean = when (value) {
            is JSONArray -> (0 until value.length()).any { belongsToShow(value.opt(it)) }
            is JSONObject -> {
                if (value.optString("realShowId") == showId || value.optString("showId") == showId) true
                else value.keys().asSequence().any { belongsToShow(value.opt(it)) }
            }
            else -> false
        }
        fun episodeShowId(value: JSONObject): String = firstText(value, "realShowId", "showId")
            .ifBlank { value.optJSONObject("action")?.optJSONObject("extra")?.optString("showId").orEmpty() }
        val searchNodes = root.optJSONObject("data")?.optJSONArray("nodes")
        val matchingShowNodes = if (showId.isBlank() || searchNodes == null) emptyList() else
            (0 until searchNodes.length()).mapNotNull { searchNodes.opt(it) }.filter(::belongsToShow)
        // Some Youku pages put showId only on the result node, not pageMap.extra.
        // That exact identity still makes unnumbered variety episodes safe to collect.
        val exactDetailShow = showId.isNotBlank() &&
            (detailShowId == showId || matchingShowNodes.isNotEmpty())
        val results = linkedMapOf<String, NetworkEpisode>()
        fun visit(value: Any?) {
            when (value) {
                is JSONArray -> for (index in 0 until value.length()) visit(value.opt(index))
                is JSONObject -> {
                    val rowShowId = episodeShowId(value)
                    if (showId.isNotBlank() && rowShowId.isNotBlank() && rowShowId != showId) return
                    val rowMatchesShow = showId.isNotBlank() && rowShowId == showId
                    val videoId = sequenceOf(value.optString("videoId"), value.optString("action_value"), value.optJSONObject("action")?.optString("value").orEmpty())
                        .firstOrNull { it.startsWith("X") }.orEmpty()
                    val title = clean(value.optString("title")
                        .ifBlank { value.optString("displayName") }
                        .ifBlank { value.optString("videoTitle") })
                    val normalized = title.filterNot(Char::isWhitespace)
                    val standaloneEpisodeLabel = Regex("^(?:\\u7b2c)?\\d{1,3}(?:\\u96c6|\\u671f|\\u8bdd|\\u8a71)$", RegexOption.IGNORE_CASE)
                        .matches(normalized) || Regex("^(?:EP|Episode)\\s*\\d{1,3}$", RegexOption.IGNORE_CASE).matches(normalized)
                    val varietyRow = (exactDetailShow || rowMatchesShow) && videoId.isNotBlank() && title.isNotBlank()
                    val numberedEpisode = (normalized.startsWith(expected) || normalized.startsWith(showBase) ||
                        ((exactDetailShow || rowMatchesShow) &&
                            (value.optInt("stage", 0) > 0 || standaloneEpisodeLabel || varietyRow))) &&
                        (standaloneEpisodeLabel || varietyRow || Regex(".*\\d+.*").matches(normalized))
                    if (videoId.isNotBlank() && numberedEpisode) {
                        val url = "https://v.youku.com/v_show/id_$videoId.html"
                        results.putIfAbsent(videoId, NetworkEpisode("youku:$videoId", title, url, isVipEpisode(value), NetworkAccessMetadata.hasAccessClassification(value)))
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) visit(value.opt(keys.next()))
                }
            }
        }
        if (matchingShowNodes.isNotEmpty()) {
            matchingShowNodes.forEach(::visit)
            // Some current Youku pages expose matching show metadata nodes,
            // but those nodes contain no episode rows. Keep the selected clip
            // from pageMap.extra as a usable episode instead of returning 0.
            if (results.isEmpty()) {
                root.optJSONObject("pageMap")?.optJSONObject("extra")?.let(::visit)
            }
        } else {
            visit(root)
        }
        val episodes = results.values.toList()
        // Keep a provider's exact cap for unnumbered card lists. Ignore stale preview
        // counts when numbered rows prove the hydration contains later episodes.
        val numbers = episodes.mapNotNull { youkuEpisodeNumber(it.title) }
        if (expectedCount > 0 && episodes.size > expectedCount && numbers.none { it > expectedCount }) {
            // Numbered main episodes must not be crowded out by unnumbered bonus clips.
            return episodes.sortedByDescending { youkuEpisodeNumber(it.title) != null }.take(expectedCount)
        }
        return episodes
    }

    private fun isYoukuPage(raw: String): Boolean = runCatching {
        val host = java.net.URI(raw).host?.lowercase().orEmpty().removePrefix("www.")
        host == "youku.com" || host.endsWith(".youku.com")
    }.getOrDefault(false)

    private fun balancedJson(text: String, start: Int): String? {
        val open = text[start]
        val close = if (open == '{') '}' else if (open == '[') ']' else return null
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
                close -> if (--depth == 0) return text.substring(start, index + 1)
            }
        }
        return null
    }

    private fun youkuEpisodes(component: JSONObject?): List<NetworkEpisode> {
        val map = component?.optJSONObject("componentMap") ?: return emptyList()
        val found = linkedMapOf<String, NetworkEpisode>()
        val componentKeys = map.keys()
        while (componentKeys.hasNext()) {
            val rows = map.optJSONObject(componentKeys.next())?.optJSONArray("data") ?: continue
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val videoId = row.optString("videoId")
                val title = row.optString("title").ifBlank { row.optString("displayName") }
                if (videoId.isBlank() || title.isBlank()) continue
                val url = "https://v.youku.com/v_show/id_${videoId}.html"
                val vipRequired = isVipEpisode(row) || NetworkAccessMetadata.requiresVip(row)
                val accessClassified = NetworkAccessMetadata.hasAccessClassification(row) || vipRequired
                found.putIfAbsent(videoId, NetworkEpisode("youku:$videoId", title, url, vipRequired, accessClassified))
            }
        }
        return found.values.toList()
    }

    internal fun parseYoukuSearchFallback(document: org.jsoup.nodes.Document, searchUrl: String): List<NetworkVideo> {
        val youku = NetworkSites.defaults.first { it.id == "youku" }
        val query = NetworkCatalog.extractSearchQuery(searchUrl).filterNot(Char::isWhitespace)
        val hydrationResults = document.select("script").asSequence()
            .mapNotNull { script ->
                val source = script.data().ifBlank { script.html() }
                val marker = source.indexOf("__INITIAL_DATA__")
                if (marker < 0) return@mapNotNull null
                val start = (marker until source.length).firstOrNull { source[it] == '{' || source[it] == '[' }
                    ?: return@mapNotNull null
                balancedJson(source, start)?.let { runCatching { JSONObject(it) }.getOrNull() }
            }
            .flatMap { root -> parseYoukuHydratedSearchResults(root, query).asSequence() }
            .toList()
        val publicClips = document.select("a[href]").mapNotNull { link ->
            val href = link.absUrl("href")
            val queryVideoId = runCatching { java.net.URI(href).rawQuery.orEmpty() }
                .getOrDefault("").let { Regex("(?:^|&)vid=(X[A-Za-z0-9=]+)(?:&|$)").find(it)?.groupValues?.getOrNull(1) }
            val canonicalVideoId = Regex("/v_show/id_(X[A-Za-z0-9+/=]+)\\.html(?:$|[?#])")
                .find(href)?.groupValues?.getOrNull(1)
            val videoId = canonicalVideoId ?: queryVideoId
            val isPublicVideoPage = canonicalVideoId != null ||
                (queryVideoId != null && href.startsWith("https://v.youku.com/video?"))
            val title = clean(link.attr("title").ifBlank { link.text() })
            if (!isPublicVideoPage || videoId == null || title.isBlank() ||
                (query.isNotBlank() && !title.filterNot(Char::isWhitespace).contains(query))) null
            else NetworkVideo(
                "youku:$videoId", title,
                if (canonicalVideoId != null) href.substringBefore('#')
                else "https://v.youku.com/v_show/id_$videoId.html",
                link.selectFirst("img")?.absUrl("src").orEmpty(), siteId = "youku",
                isSupplementary = NetworkSearchResultPolicy.isSupplementary(title)
            )
        }
        val pageResults = NetworkCatalog.parse(youku, searchUrl, document)
            .filter { isYoukuPage(it.url) &&
                (query.isBlank() || it.title.filterNot(Char::isWhitespace).contains(query)) }
            .map { it.copy(id = "youku:${it.id}", siteId = "youku") }
        return (hydrationResults + publicClips + pageResults)
            .distinctBy { it.url }
    }

    private fun parseYoukuHydratedSearchResults(root: JSONObject, query: String): List<NetworkVideo> {
        val wantedTitle = clean(query).filterNot(Char::isWhitespace)
        if (wantedTitle.isBlank()) return emptyList()
        val shows = linkedMapOf<String, JSONObject>()
        fun visit(value: Any?) {
            when (value) {
                is JSONObject -> {
                    val common = value.optJSONObject("data") ?: value
                    val title = firstText(common.optJSONObject("titleDTO"), "displayName", "title", "text", "name")
                        .ifBlank { firstText(common, "title", "showName", "name") }
                    val titleKey = clean(title).filterNot(Char::isWhitespace)
                    val showId = firstText(common, "realShowId", "showId")
                    if (titleKey == wantedTitle && showId.isNotBlank() &&
                        (common.optInt("isYouku", 0) == 1 || common.has("episodeCollect") || common.has("episodeTotal"))) {
                        shows.putIfAbsent(showId, common)
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) visit(value.opt(keys.next()))
                }
                is JSONArray -> for (index in 0 until value.length()) visit(value.opt(index))
            }
        }
        visit(root)
        return shows.map { (showId, common) ->
            val title = firstText(common.optJSONObject("titleDTO"), "displayName", "title", "text", "name")
                .ifBlank { firstText(common, "title", "showName", "name") }
            val episodeCount = maxOf(common.optInt("episodeCollect"), common.optInt("episodeTotal"))
            val episodes = parseYoukuEpisodeHydration(root, title, showId, episodeCount)
            val poster = https(common.optJSONObject("posterDTO")?.optString("vThumbUrl").orEmpty())
            NetworkVideo(
                id = "youku:$showId",
                title = clean(title),
                url = "https://www.youku.com/show_page/id_$showId.html",
                poster = poster,
                episodeCount = episodeCount,
                siteId = "youku",
                episodes = episodes,
                episodeCollectionId = showId
            )
        }
    }
}
