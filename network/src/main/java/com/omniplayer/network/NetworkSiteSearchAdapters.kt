package com.omniplayer.network

import com.omniplayer.network.model.*

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.URLEncoder

/** Native site adapters use public search/detail data and never request member or playback signatures. */
internal object NetworkSiteSearchAdapters {
    internal data class PublicMediaResolution(
        val mediaUrl: String = "",
        val accessRestriction: String = ""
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
    /**
     * Native provider pipeline. Each site owns its public search, episode-list,
     * and public-media rules; custom sites continue through NetworkCatalog's
     * generic HTML adapter. Keeping the three stages together prevents a site
     * from accidentally using another provider's playback rules.
     */
    private data class ProviderAdapter(
        val search: (String) -> List<NetworkVideo>,
        val episodes: (NetworkVideo) -> EpisodeLookup = { EpisodeLookup() },
        val publicMedia: (NetworkEpisode, org.jsoup.nodes.Document?) -> String = { _, _ -> "" }
    )

    private val bilibiliViewCache = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
    private const val agent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    private const val youkuPageAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36"

    private val providers by lazy {
        mapOf(
            "youku" to ProviderAdapter({ query -> NetworkYoukuSearchStrategy.searchPage(query, 1).videos }, NetworkYoukuSearchStrategy::fetchEpisodes, { episode, document ->
                NetworkYoukuSearchStrategy.resolvePublicMedia(episode, document)
            }),
            "iqiyi" to ProviderAdapter({ query -> NetworkIqiyiSearchStrategy.searchPage(query, 1).videos }, NetworkIqiyiSearchStrategy::fetchEpisodes),
            "tencent" to ProviderAdapter({ query -> NetworkTencentSearchStrategy.searchPage(query, 1).videos }, NetworkTencentSearchStrategy::fetchEpisodes, { episode, _ -> NetworkTencentSearchStrategy.resolvePublicMedia(episode) }),
            "mango" to ProviderAdapter({ query -> NetworkMangoSearchStrategy.searchPage(query, 1).videos }, NetworkMangoSearchStrategy::fetchEpisodes),
            "bilibili" to ProviderAdapter({ query -> NetworkBilibiliSearchStrategy.searchPage(query, 1).videos }, NetworkBilibiliSearchStrategy::fetchEpisodes, { episode, _ -> NetworkBilibiliSearchStrategy.resolvePublicMedia(episode) })
        )
    }

    fun fetch(site: NetworkSite, query: String): List<NetworkVideo> = fetch(site, query, 1)

    fun fetch(site: NetworkSite, query: String, page: Int): List<NetworkVideo> {
        return fetchSearchPage(site, query, page).videos
    }

    fun fetchSearchPage(site: NetworkSite, query: String, page: Int): SearchPage {
        var lastError: Throwable? = null
        repeat(2) { attempt ->
            val result = runCatching { fetchPage(site, query, page) }
            if (result.isSuccess) return result.getOrThrow()
            lastError = result.exceptionOrNull()
            if (attempt == 0) Thread.sleep(250L)
        }
        NetworkDiagnostics.warn("NetworkSearch", "${site.id} search failed after retry", lastError)
        return SearchPage()
    }

    private fun fetchPage(site: NetworkSite, query: String, page: Int): SearchPage = runCatching {
        when (site.id.lowercase()) {
            "youku" -> NetworkYoukuSearchStrategy.searchPage(query, page)
            "iqiyi" -> NetworkIqiyiSearchStrategy.searchPage(query, page)
            "tencent" -> NetworkTencentSearchStrategy.searchPage(query, page)
            "mango" -> NetworkMangoSearchStrategy.searchPage(query, page)
            "bilibili" -> NetworkBilibiliSearchStrategy.searchPage(query, page)
            else -> SearchPage(providers[site.id.lowercase()]?.search?.invoke(query).orEmpty())
        }
    }.getOrThrow()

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
                            when (it) { "true", "1" -> explicit += true; "false", "0" -> explicit += false }
                        }
                    }
                    "totalpage", "totalpages", "pagetotal", "numpages", "pagecount" ->
                        entry?.toString()?.toIntOrNull()?.takeIf { it > 0 }?.let(lastPage::add)
                }
            }
        }
        // Prefer provider pagination metadata. Do not show a dead next button on
        // the final short page merely because it returned at least one card.
        if (explicit.any { !it }) return false
        if (explicit.any { it }) return true
        val declaredLastPage = lastPage.maxOrNull()
        if (declaredLastPage != null) return page < declaredLastPage
        return resultCount >= pageSize
    }

    fun fetchEpisodes(site: NetworkSite, video: NetworkVideo): List<NetworkEpisode> =
        fetchEpisodeLookup(site, video).episodes

    fun fetchEpisodeLookup(site: NetworkSite, video: NetworkVideo): EpisodeLookup = runCatching {
        providers[site.id.lowercase()]?.episodes?.invoke(video) ?: EpisodeLookup()
    }.onFailure { NetworkDiagnostics.warn("NetworkEpisodes", "${site.id} episode lookup failed", it) }.getOrDefault(EpisodeLookup())

    fun resolvePublicMedia(site: NetworkSite, episode: NetworkEpisode, document: org.jsoup.nodes.Document?): String {
        return runCatching { providers[site.id.lowercase()]?.publicMedia?.invoke(episode, document).orEmpty() }
            .onFailure { NetworkDiagnostics.warn("NetworkPublicMedia", "${site.id} public media lookup failed", it) }
            .getOrDefault("")
    }

    internal fun providerSiteIds(): Set<String> = providers.keys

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
                // Youku's federated search cards can advertise a Mango or Tencent
                // play button. Do not silently route a Youku result to that provider;
                // use Youku's canonical show identity and keep the feature ownership.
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
                add(NetworkVideo("youku:$id", clean(title), officialYoukuUrl, https(poster), common.optString("feature"), episodeCount = common.optInt("episodeTotal"), siteId = "youku", episodes = ownedEpisodes, episodeCollectionId = common.optString("realShowId").ifBlank { showId.ifBlank { id } }, vipRequired = vipOnly))
            }
        }.distinctBy { it.url }
    }

    internal fun parseIqiyi(json: JSONObject): List<NetworkVideo> {
        val docs = json.optJSONObject("data")?.optJSONArray("docinfos") ?: return emptyList()
        return buildList {
            for (index in 0 until docs.length()) {
                val album = docs.optJSONObject(index)?.optJSONObject("albumDocInfo") ?: continue
                val id = album.optString("albumId")
                val title = album.optString("albumTitle")
                val target = https(album.optString("albumLink"))
                if (id.isBlank() || title.isBlank() || !target.startsWith("https://")) continue
                val albumVip = NetworkAccessMetadata.hasExplicitVipFlag(album)
                val episodeItems = album.optJSONArray("videoinfos")
                val episodes = buildList {
                    if (episodeItems != null) for (episodeIndex in 0 until episodeItems.length()) {
                        val item = episodeItems.optJSONObject(episodeIndex) ?: continue
                        val episodeUrl = https(item.optString("itemLink"))
                        if (episodeUrl.startsWith("https://")) {
                            val label = item.optString("itemTitle").ifBlank { item.optString("itemNumber") }
                            add(NetworkEpisode(
                                "iqiyi:$id:${item.optString("itemNumber").ifBlank { episodeIndex.toString() }}",
                                label, episodeUrl, albumVip || isVipEpisode(item), NetworkAccessMetadata.hasAccessClassification(item)
                            ))
                        }
                    }
                }
                add(NetworkVideo(
                    "iqiyi:$id", clean(title), target, https(album.optString("albumImg")),
                    album.optString("description"), episodeCount = album.optInt("itemTotalNumber"),
                    siteId = "iqiyi", episodes = episodes,
                    episodeCollectionId = album.optString("qipu_id").ifBlank { id },
                    vipRequired = albumVip
                ))
            }
        }.distinctBy { it.url }
    }

    internal fun fetchIqiyiEpisodes(collectionId: String): List<NetworkEpisode> {
        if (collectionId.isBlank()) return emptyList()
        val episodes = linkedMapOf<String, NetworkEpisode>()
        var page = 1
        var total = Int.MAX_VALUE
        while (page <= 10 && episodes.size < total) {
            val payload = getJson(
                "https://pcw-api.iqiyi.com/albums/album/avlistinfo?aid=${enc(collectionId)}&page=$page&size=100",
                "https://www.iqiyi.com/"
            )
            if (payload.optString("code") != "A00000") break
            val data = payload.optJSONObject("data") ?: break
            total = data.optInt("total", data.optInt("videoCount", total))
            val rows = data.optJSONArray("epsodelist") ?: data.optJSONArray("episodeList") ?: break
            if (rows.length() == 0) break
            parseIqiyiEpisodes(payload, collectionId).forEach { episodes.putIfAbsent(it.pageUrl, it) }
            if (!data.optBoolean("hasMore", page * rows.length() < total) || rows.length() < 100) break
            page++
        }
        return episodes.values.toList()
    }

    /** The search API previews only a few episodes. This public series result page hydrates
     * the complete list that is otherwise hidden behind the native “more” navigation row. */
    internal fun fetchYoukuEpisodes(video: NetworkVideo): List<NetworkEpisode> = fetchYoukuEpisodeLookup(video).episodes

    internal fun fetchYoukuEpisodeLookup(video: NetworkVideo): EpisodeLookup {
        if (!video.url.startsWith("https://v.youku.com/v_show/") &&
            !video.url.startsWith("https://www.youku.com/show_page/")) return EpisodeLookup()
        val archiveUrl = youkuArchiveUrl(video.episodeCollectionId)
        val archive = archiveUrl?.let {
            runCatching { fetchYoukuEpisodePage(video, youkuPageAgent, it) }.getOrDefault(EpisodeLookup())
        } ?: EpisodeLookup()
        if (archive.accessRestriction.isNotBlank()) return archive
        if (video.episodeCount > 0 && archive.episodes.size >= video.episodeCount) return archive
        // The public detail endpoint intermittently returns an empty shell. A
        // successful partial response is kept while the next attempt uses the
        // other browser agent; never replace it with a smaller episode list.
        var best = archive
        for (userAgent in listOf(youkuPageAgent, agent, youkuPageAgent, agent)) {
            val result = runCatching { fetchYoukuEpisodePage(video, userAgent) }.getOrDefault(EpisodeLookup())
            if (result.accessRestriction.isNotBlank()) return result
            if (result.episodes.size > best.episodes.size) best = result
            if (video.episodeCount > 0 && best.episodes.size >= video.episodeCount) break
        }
        return best
    }

    private fun fetchYoukuEpisodePage(video: NetworkVideo, userAgent: String, pageUrl: String = video.url): EpisodeLookup {
        val document = NetworkHttp.connect(pageUrl).userAgent(userAgent)
            .header("Referer", "https://www.youku.com/").timeout(20_000).followRedirects(true).get()
        val accessRestriction = NetworkAccessMetadata.restriction(document)
        if (accessRestriction.isNotBlank()) return EpisodeLookup(accessRestriction = accessRestriction)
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
        return EpisodeLookup(parsed)
    }

    internal fun youkuArchiveUrl(collectionId: String): String = collectionId
        .takeIf { it.matches(Regex("[A-Za-z0-9]+")) }
        ?.let { "https://list.youku.com/show/id_$it.html" }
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

    internal fun resolveYoukuPublicMediaResult(pageUrl: String, document: org.jsoup.nodes.Document): PublicMediaResolution {
        if (!pageUrl.startsWith("https://v.youku.com/v_show/")) return PublicMediaResolution()
        val html = document.html()
        val ckey = Regex("\\\"defaultCkey\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"").find(html)?.groupValues?.getOrNull(1).orEmpty()
        val videoId = Regex("\\\"videoId\\\"\\s*:\\s*\\\"(X[A-Za-z0-9+/=]+)\\\"").find(html)?.groupValues?.getOrNull(1)
            ?: Regex("[?&]vid=(X[A-Za-z0-9+/=]+)").find(pageUrl)?.groupValues?.getOrNull(1)
            ?: Regex("/v_show/id_(X[A-Za-z0-9+/=]+)\\.html").find(pageUrl)?.groupValues?.getOrNull(1)
            ?: return PublicMediaResolution()
        if (ckey.isBlank()) return PublicMediaResolution()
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
        }.getOrNull() ?: return PublicMediaResolution()
        val payload = runCatching { JSONObject(response) }.getOrNull() ?: return PublicMediaResolution()
        return parseYoukuUpsResolution(payload)
    }

    internal fun parseYoukuUpsResolution(payload: JSONObject): PublicMediaResolution {
        val error = payload.optJSONObject("data")?.optJSONObject("error")
        if (error != null && error.optInt("code", 0) == -6004) {
            return PublicMediaResolution(accessRestriction = "\u8be5\u89c6\u9891\u88ab\u89c6\u9891\u7f51\u7ad9\u9650\u5236\u64ad\u653e")
        }
        return PublicMediaResolution(mediaUrl = parseYoukuUpsMedia(payload))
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

    private fun isPublicPlaybackUrl(value: String): Boolean = value.startsWith("https://", true) &&
        listOf(".mp4", ".m3u8", ".mpd", ".m4v", ".webm").any(value.substringBefore('?').lowercase()::endsWith)

    /** Request the provider's play metadata for the selected episode. */
    internal fun resolveTencentPublicMedia(episode: NetworkEpisode): String =
        resolveTencentPublicMediaResult(episode).mediaUrl

    internal fun resolveTencentPublicMediaResult(episode: NetworkEpisode): PublicMediaResolution {
        val videoId = tencentVideoId(episode.pageUrl) ?: return PublicMediaResolution()
        if (!episode.pageUrl.startsWith("https://v.qq.com/")) return PublicMediaResolution()
        val response = runCatching {
            NetworkHttp.connect("https://vv.video.qq.com/getinfo?vids=${enc(videoId)}&platform=101001&charge=0&otype=json&defn=shd")
                .userAgent(agent).header("Referer", episode.pageUrl).timeout(12_000)
                .ignoreContentType(true).execute().body()
        }.getOrNull() ?: return PublicMediaResolution()
        return PublicMediaResolution(mediaUrl = parseTencentPublicMedia(response))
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
        val base = video.optJSONObject("ul")?.optJSONArray("ui")?.optJSONObject(0)?.optString("url")
            ?.takeIf { it.startsWith("https://", true) } ?: return ""
        val resolved = base.trimEnd('/') + "/" + filename + (if ('?' in base) "&" else "?") + "vkey=" + enc(key)
        return resolved.takeIf(::isPublicPlaybackUrl).orEmpty()
    }

    private fun tencentPayload(response: String): JSONObject? {
        val jsonText = response.trim().removePrefix("QZOutputJson=").trim().removeSuffix(";").trim()
        return runCatching { JSONObject(jsonText) }.getOrNull()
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
        if (matchingShowNodes.isNotEmpty()) matchingShowNodes.forEach(::visit) else visit(root)
        val episodes = results.values.toList()
        return if (expectedCount > 0) episodes.take(expectedCount) else episodes
    }


    private fun isVipEpisode(value: JSONObject): Boolean = NetworkAccessMetadata.hasExplicitVipFlag(value)

    /** Only structured episode-count metadata is trusted; titles and promo copy are not. */
    private fun officialEpisodeCount(value: String): Int = Regex("(?:\\x{5168}|\\x{5171})?\\s*(\\d{1,3})\\s*(?:\\x{96c6}|\\x{671f})(?:\\x{5168}|\\x{5b8c})?")
        .find(value)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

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

    internal fun parseIqiyiEpisodes(payload: JSONObject, collectionId: String): List<NetworkEpisode> {
        val data = payload.optJSONObject("data") ?: return emptyList()
        val rows = data.optJSONArray("epsodelist") ?: data.optJSONArray("episodeList") ?: return emptyList()
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val title = clean(row.optString("name").ifBlank { row.optString("shortTitle") })
                val url = https(row.optString("playUrl")).substringBefore('#')
                if (title.isBlank() || title.contains("更多") || !url.startsWith("https://")) continue
                val id = row.optString("tvId").ifBlank { url.substringBefore('?') }
                add(NetworkEpisode("iqiyi:$collectionId:$id", title, url, isVipEpisode(row), NetworkAccessMetadata.hasAccessClassification(row)))
            }
        }.distinctBy { it.pageUrl }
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
                    add(NetworkVideo(
                        "bilibili:$id", title, target, poster, clean(firstText(item, "desc", "description").ifBlank { firstText(media, "desc", "description") }),
                        episodeCount = if (onlyTransportChunks) 0 else maxOf(declaredCount, episodes.size),
                        siteId = "bilibili", episodes = episodes,
                        episodeCollectionId = seasonId.takeIf { resultType != "video" }.orEmpty(),
                        vipRequired = cardVip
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

    private fun isYoukuPage(raw: String): Boolean = runCatching {
        val host = java.net.URI(raw).host?.lowercase().orEmpty().removePrefix("www.")
        host == "youku.com" || host.endsWith(".youku.com")
    }.getOrDefault(false)

    internal fun episodeNumber(title: String): Int? = Regex("""(?:(?:\x{7B2C}\s*)?(\d{1,3})\s*(?:\x{96C6}|\x{671F}|\x{8BDD}|\x{8A71})|episode\s*(\d{1,3}))""", RegexOption.IGNORE_CASE).find(title)?.let { it.groupValues[1].ifBlank { it.groupValues[2] }.toIntOrNull() }

    internal fun parseMango(json: JSONObject): List<NetworkVideo> {
        val contents = json.optJSONObject("data")?.optJSONArray("contents") ?: return emptyList()
        val output = linkedMapOf<String, NetworkVideo>()
        for (index in 0 until contents.length()) {
            val block = contents.optJSONObject(index) ?: continue
            val items = block.optJSONArray("data") ?: block.optJSONArray("list") ?: JSONArray().put(block)
            for (itemIndex in 0 until items.length()) {
                val item = items.optJSONObject(itemIndex) ?: continue
                val title = cleanSearchTitle(firstText(item, "title", "name", "videoName", "t1"))
                val target = https(firstText(item, "url", "href", "link", "pc", "playUrl"))
                if (title.isBlank() || !target.startsWith("https://")) continue
                val id = firstText(item, "vid", "id", "videoId", "cid").ifBlank { target.substringAfterLast('/') }
                val collectionId = Regex("mgtv\\.com/b/(\\d+)").find(target)?.groupValues?.getOrNull(1).orEmpty()
                output.putIfAbsent(target, NetworkVideo(
                    "${siteIdFor(target)}:$id", title, target,
                    https(firstText(item, "img", "image", "cover", "pic")),
                    firstText(item, "desc", "description"),
                    episodeCount = item.optInt("videoCount", item.optInt("episodeCount")),
                    siteId = siteIdFor(target), episodeCollectionId = collectionId,
                    vipRequired = NetworkAccessMetadata.hasExplicitVipFlag(item)
                ))
            }
        }
        return output.values.toList()
    }

    internal fun youkuSearchApiUrl(query: String, page: Int = 1): String =
        NetworkYoukuSearchStrategy.searchApiUrl(query, page)

    internal fun selectProviderSearchResults(providerId: String, results: List<NetworkVideo>): List<NetworkVideo> =
        results.filter { it.siteId.equals(providerId, ignoreCase = true) }.distinctBy { it.url }

    internal fun parseYoukuSearchFallback(document: org.jsoup.nodes.Document, searchUrl: String): List<NetworkVideo> {
        val youku = NetworkSites.defaults.first { it.id == "youku" }
        val query = NetworkCatalog.extractSearchQuery(searchUrl).filterNot(Char::isWhitespace)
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
                link.selectFirst("img")?.absUrl("src").orEmpty(), siteId = "youku"
            )
        }
        val pageResults = NetworkCatalog.parse(youku, searchUrl, document)
            .filter { isYoukuPage(it.url) &&
                (query.isBlank() || it.title.filterNot(Char::isWhitespace).contains(query)) }
            .map { it.copy(id = "youku:${it.id}", siteId = "youku") }
        return (publicClips + pageResults)
            .distinctBy { it.url }
    }
    internal fun iqiyiSearchApiUrl(query: String, page: Int = 1): String =
        NetworkIqiyiSearchStrategy.searchApiUrl(query, page)

    internal fun bilibiliMediaSearchApiUrl(query: String, page: Int = 1): String =
        NetworkBilibiliSearchStrategy.mediaSearchApiUrl(query, page)

    internal fun bilibiliVideoSearchApiUrl(query: String, page: Int = 1): String =
        NetworkBilibiliSearchStrategy.videoSearchApiUrl(query, page)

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
                    ?: previewEpisodes.size
                val id = firstText(row, "season_id", "media_id", "id").ifBlank { seasonId }
                val posterRaw = firstText(row, "cover", "pic").ifBlank { firstText(media, "cover", "pic") }
                val poster = posterRaw.let { if (it.startsWith("//")) "https:$it" else https(it) }
                add(NetworkVideo(
                    id = "bilibili:$id", title = title, url = target, poster = poster,
                    description = clean(firstText(row, "desc", "description").ifBlank { firstText(media, "desc", "description") }),
                    episodeCount = maxOf(episodeCount, previewEpisodes.size), siteId = "bilibili",
                    episodes = previewEpisodes, episodeCollectionId = seasonId
                ))
            }
        }.distinctBy { it.url }
    }

    internal fun tencentSearchApiBody(query: String, page: Int = 1): JSONObject =
        NetworkTencentSearchStrategy.searchBody(query, page)

    internal fun mangoSearchApiUrl(query: String, page: Int = 1): String =
        NetworkMangoSearchStrategy.searchApiUrl(query, page)

    /** Reads the public episode list used by the official Mango detail page. */
    internal fun fetchMangoEpisodes(video: NetworkVideo): List<NetworkEpisode> {
        // Mango search also returns related-clip collections for standalone videos.
        // Without an explicit episode count, those rows can belong to other shows.
        if (video.episodeCount <= 0) return emptyList()
        val match = Regex("mgtv\\.com/b/(\\d+)/(\\d+)").find(video.url) ?: return emptyList()
        val collectionId = video.episodeCollectionId.ifBlank { match.groupValues[1] }
        val currentVideoId = match.groupValues[2]
        val found = linkedMapOf<String, NetworkEpisode>()
        for (page in 1..10) {
            val url = "https://mobile.api.mgtv.com/vod/video/positives?clipId=${enc(collectionId)}&mainClipId=${enc(collectionId)}&videoId=${enc(currentVideoId)}&page=$page&pageNum=$page&pageSize=60&t_mainClipId=${enc(collectionId)}&t_mainDisplayType=2&t_positiveVodRework=1&t_relClipIds=&t_seriesClipIds=${enc(collectionId)}&t_userIsVip=unknown&t_videoId=${enc(currentVideoId)}&vodAbStrategy=1"
            val payload = runCatching { getJson(url, video.url) }.getOrNull() ?: break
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
        val seasonRows = bilibiliSeasonEpisodeRows(viewData)
        if (seasonRows.isNotEmpty()) {
            val seasonVip = isVipEpisode(data)
            return buildList {
                for ((index, row) in seasonRows.withIndex()) {
                    val epId = firstText(row, "id", "ep_id", "epid")
                    val arc = row.optJSONObject("arc")
                    val bvid = firstText(row, "bvid").ifBlank { firstText(arc, "bvid") }
                    val aid = firstText(row, "aid").ifBlank { firstText(arc, "aid") }
                    val pageNo = row.optInt("page", 1).coerceAtLeast(1)
                    // A season episode id is the strongest per-episode identity.
                    // share_url often points to the season landing page, so using
                    // it first made every row open the same/default episode.
                    val url = when {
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
        val bvid = viewData.optString("bvid").ifBlank { bvidHint.orEmpty() }
        val pages = viewData.optJSONArray("pages") ?: return emptyList()
        val videoVip = isVipEpisode(viewData) || (viewData.optJSONObject("rights")?.optInt("ugcPay", 0) ?: 0) > 0
        if (bvid.isBlank()) return emptyList()
        return buildList {
            for (index in 0 until pages.length()) {
                val page = pages.optJSONObject(index) ?: continue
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
            val bvid = selected?.optString("bvid").orEmpty()
            val cid = selected?.optLong("cid", 0L) ?: 0L
            if (bvid.isNotBlank() && cid > 0L) {
                val response = runCatching { getJson(bilibiliPublicPlayUrl(bvid, cid), episode.pageUrl) }.getOrNull()
                return response?.let(::parseBilibiliPublicTracks) ?: PublicMediaTracks()
            }
            val response = runCatching {
                getJson(bilibiliPgcPublicPlayUrl(epId), episode.pageUrl)
            }.getOrNull()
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
            view = runCatching {
                getJson("https://api.bilibili.com/x/web-interface/view?bvid=${enc(bvid)}", episode.pageUrl)
            }.onFailure {
                NetworkDiagnostics.warn("NetworkBilibiliPlayback", "canonical view lookup failed for page=$pageNumber", it)
            }.getOrNull()
            view?.takeIf { it.optInt("code", -1) == 0 }?.let { bilibiliViewCache[bvid] = it }
            viewPages = view?.takeIf { it.optInt("code", -1) == 0 }
                ?.optJSONObject("data")?.optJSONArray("pages")
            cid = bilibiliPageCid(viewPages, pageNumber)
        }
        if (cid == null) {
            cid = runCatching {
                getJson("https://api.bilibili.com/x/player/pagelist?bvid=${enc(bvid)}", episode.pageUrl)
            }.onFailure {
                NetworkDiagnostics.warn("NetworkBilibiliPlayback", "page-list lookup failed for page=$pageNumber", it)
            }.getOrNull()?.takeIf { it.optInt("code", -1) == 0 }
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
        val play = runCatching {
            // Bilibili returns CDN URLs that are rejected with HTTP 403 unless
            // the public HTML5 playback platform is requested explicitly.
            getJson(bilibiliPublicPlayUrl(bvid, selectedCid), episode.pageUrl)
        }.onFailure {
            NetworkDiagnostics.warn("NetworkBilibiliPlayback", "play URL lookup failed for page=$pageNumber", it)
        }.getOrNull() ?: return PublicMediaTracks()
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

    internal fun getJson(url: String, referer: String = ""): JSONObject {
        val connection = NetworkHttp.connect(url).userAgent(agent).header("Accept-Language", "zh-CN,zh;q=0.9")
            .ignoreContentType(true).timeout(20_000)
        if (referer.isNotBlank()) connection.header("Referer", referer)
        return JSONObject(connection.execute().body())
    }

    private fun firstText(value: JSONObject?, vararg keys: String): String = value?.let { obj ->
        keys.asSequence().map { obj.optString(it).trim() }.firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()
    }.orEmpty()

    private fun episodeArray(items: JSONArray?, titleKey: String, urlKey: String): List<NetworkEpisode> {
        if (items == null) return emptyList()
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val url = https(item.optString(urlKey))
                val title = item.optString(titleKey).ifBlank { item.optString("itemNumber") }
                if (url.startsWith("https://") && title.isNotBlank()) add(NetworkEpisode("episode:${url.substringBefore('?')}", title, url, isVipEpisode(item), NetworkAccessMetadata.hasAccessClassification(item)))
            }
        }.distinctBy { it.pageUrl }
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
                found.putIfAbsent(videoId, NetworkEpisode("youku:$videoId", title, url, isVipEpisode(row), NetworkAccessMetadata.hasAccessClassification(row)))
            }
        }
        return found.values.toList()
    }

    private fun https(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", true) -> "https://${value.substringAfter("http://")}"
        value.startsWith("https://", true) -> value
        else -> ""
    }

    private fun cleanSearchTitle(value: String): String = value.lineSequence()
        .map(String::trim)
        .filter { line -> line.isNotBlank() && !Regex("^(?:VIP|大会员|会员|独播|付费)$", RegexOption.IGNORE_CASE).matches(clean(line)) }
        .joinToString(" ")
        .let(::clean)

    private fun clean(value: String): String = Jsoup.parse(value, "", Parser.htmlParser()).text().trim()
    private fun siteIdFor(url: String): String = when {
        url.contains("iqiyi.com", true) -> "iqiyi"
        url.contains("v.qq.com", true) -> "tencent"
        url.contains("youku.com", true) -> "youku"
        url.contains("bilibili.com", true) || url.contains("b23.tv", true) -> "bilibili"
        else -> "mango"
    }
    private fun siteIdForSearchUrl(url: String): String = when {
        url.contains("iqiyi.com", true) -> "iqiyi"
        url.contains("v.qq.com", true) -> "tencent"
        url.contains("youku.com", true) -> "youku"
        url.contains("mgtv.com", true) -> "mango"
        url.contains("bilibili.com", true) || url.contains("b23.tv", true) -> "bilibili"
        else -> "youku"
    }
    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
