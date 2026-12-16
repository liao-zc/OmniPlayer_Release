package com.omniplayer.network

import com.omniplayer.network.NetworkSiteSearchAdapters.clean
import com.omniplayer.network.NetworkSiteSearchAdapters.enc
import com.omniplayer.network.NetworkSiteSearchAdapters.https
import com.omniplayer.network.NetworkSiteSearchAdapters.isVipEpisode
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkSite
import com.omniplayer.network.model.NetworkVideo
import org.json.JSONObject

/** Owns iQIYI search requests, page selection, pagination metadata, and episode parsing. */
internal object NetworkSearchStrategy_Iqiyi {
    private const val HOME_RECOMMENDATION_QUERY = "热播"

    /** Single source of truth for this site's public search and episode rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes
    )

    /** This site's DOM rules; shared by HTML search and detail parsing. */
    internal val siteRules = NetworkSiteRules(
        searchCards = ".qy-mod-li, .qy-mod-cover, .qy-mod-list li, .result-item, article",
        titleSelectors = ".qy-mod-cover-title, .qy-mod-link, [class*=title], h2, img[alt], a[title]",
        posterSelectors = ".qy-mod-cover img, img[data-src], img[data-original], img[src]",
        detailTitleSelectors = ".qy-anc-title, .album-title, h1, [class*=title]",
        episodeSelectors = ".qy-episode a[href], .episode-item a[href], .qy-mod-episode a[href], $NETWORK_COMMON_EPISODE_SELECTORS",
        mediaSelectors = "video[src], video source[src], .iqp-playbox video[src], $NETWORK_COMMON_MEDIA_SELECTORS"
    )

    /** The album API can return one navigation row while search supplies exact video pages. */
    internal val detailPolicy = object : NetworkSiteDetailPolicy {
        override val crawlDetailPages: Boolean = true

        override fun assembleEpisodes(
            site: NetworkSite,
            video: NetworkVideo,
            providerEpisodes: List<NetworkEpisode>,
            pageEpisodes: List<NetworkEpisode>,
            nativeProvider: Boolean
        ): List<NetworkEpisode> = selectEpisodeCandidates(site, video, providerEpisodes).ifEmpty { pageEpisodes }

        override fun isSearchVideoPath(path: String): Boolean =
            Regex("/(?:a|v|w)_[A-Za-z0-9]+\\.html$").containsMatchIn(path)
    }

    internal fun selectEpisodeCandidates(
        site: NetworkSite,
        video: NetworkVideo,
        providerEpisodes: List<NetworkEpisode>
    ): List<NetworkEpisode> {
        val preview = video.episodes
        val exactAlbumVideos = preview.isNotEmpty() && preview.all { episode ->
            episode.id.startsWith("${video.id}:") &&
                NetworkCatalog.isOfficialSitePage(site, episode.pageUrl) &&
                episode.pageUrl.contains("/v_")
        }
        return if (exactAlbumVideos && preview.size > providerEpisodes.size) {
            preview.sortedWith(compareBy { episode ->
                Regex("第\\s*(\\d{1,3})\\s*[集期]").find(episode.title)
                    ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE
            })
        } else providerEpisodes
    }

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup =
        NetworkSiteSearchAdapters.EpisodeLookup(
            fetchIqiyiEpisodes(video.episodeCollectionId.ifBlank { iqiyiAlbumId(video.url) })
        )

    internal fun iqiyiAlbumId(pageUrl: String): String = Regex("""/(?:a|v|w)_([^/?#.]+)\.html""")
        .find(pageUrl)?.groupValues?.getOrNull(1).orEmpty()

    internal fun iqiyiAlbumIdFromEpisodeHtml(html: String, episodeId: String): String {
        val pattern = """(?:qipu_id|qipuId|album_id|albumId|aid)["']?\s*[:=]\s*["']?([A-Za-z0-9_-]{6,})"""
        return Regex(pattern, RegexOption.IGNORE_CASE)
            .findAll(html)
            .map { it.groupValues[1] }
            .firstOrNull { it != episodeId }
            .orEmpty()
    }

    internal fun iqiyiAlbumIdFromEpisodePage(pageUrl: String): String {
        val episodeId = iqiyiAlbumId(pageUrl)
        val document = runCatching { NetworkCatalog.fetchPublicDocument(pageUrl) }.getOrNull() ?: return ""
        return iqiyiAlbumIdFromEpisodeHtml(document.html(), episodeId)
    }

    internal fun searchApiUrl(query: String, page: Int = 1): String =
        "https://mesh.if.iqiyi.com/portal/lw/search/homePage?key=${NetworkSiteSearchAdapters.encodeQuery(query)}&page=${page.coerceAtLeast(1)}&pageNo=${page.coerceAtLeast(1)}"

    /** Uses iQIYI's public discovery feed, which returns its current popular albums. */
    fun recommendationPage(page: Int): NetworkSiteSearchAdapters.SearchPage {
        val payload = NetworkSiteSearchAdapters.getJson(searchApiUrl(HOME_RECOMMENDATION_QUERY, page))
        return NetworkSiteSearchAdapters.SearchPage(parseIqiyiRecommendations(payload))
    }

    internal fun parseIqiyiRecommendations(payload: JSONObject): List<NetworkVideo> {
        val albums = payload.optJSONObject("data")?.optJSONArray("intentAlbum") ?: return emptyList()
        return buildList {
            for (index in 0 until albums.length()) {
                val album = albums.optJSONObject(index) ?: continue
                if (!album.optString("siteId").equals("iqiyi", ignoreCase = true)) continue
                val albumId = album.optString("qipuId")
                    .ifBlank { album.optString("albumId") }
                val episodeId = album.optString("playQipuId")
                val title = clean(album.optString("title"))
                if (albumId.isBlank() || episodeId.isBlank() || title.isBlank()) continue
                add(NetworkVideo(
                    id = "iqiyi:$albumId",
                    title = title,
                    url = "https://www.iqiyi.com/a_$albumId.html",
                    poster = https(album.optString("img")),
                    description = clean(album.optString("promptDesc")),
                    siteId = "iqiyi",
                    searchSiteId = "iqiyi",
                    episodeCollectionId = albumId
                ))
            }
        }.distinctBy(NetworkVideo::url)
    }

    fun searchPage(query: String, page: Int): NetworkSiteSearchAdapters.SearchPage {
        val payload = NetworkSiteSearchAdapters.getJson(searchApiUrl(query, page))
        val rows = payload.optJSONObject("data")?.optJSONArray("docinfos")?.length() ?: 0
        val results = parseIqiyi(payload)
        return NetworkSiteSearchAdapters.SearchPage(
            results,
            NetworkSiteSearchAdapters.hasNextSearchPage(payload, page, rows, 20)
        )
    }

    internal fun parseIqiyi(json: JSONObject): List<NetworkVideo> {
        val docs = json.optJSONObject("data")?.optJSONArray("docinfos") ?: return emptyList()
        return buildList {
            for (index in 0 until docs.length()) {
                val album = docs.optJSONObject(index)?.optJSONObject("albumDocInfo") ?: continue
                val target = https(album.optString("albumLink"))
                val id = album.optString("albumId")
                    .ifBlank { album.optString("qipu_id") }
                    .ifBlank { iqiyiAlbumId(target) }
                val title = album.optString("albumTitle")
                if (id.isBlank() || title.isBlank() || !target.startsWith("https://")) continue
                val playbackSiteId = NetworkCatalog.officialSiteForUrl(target)?.id ?: "iqiyi"
                val sortMetadata = NetworkSearchResultPolicy.metadata(album)
                val supplementary = NetworkSearchResultPolicy.isSupplementaryResult(album, title)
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
                    album.optString("description"),
                    siteId = playbackSiteId, searchSiteId = "iqiyi",
                    episodes = if (supplementary) emptyList() else episodes,
                    episodeCollectionId = if (supplementary) "" else when (playbackSiteId) {
                        "tencent" -> Regex("/x/cover/([^/?#]+)").find(target)?.groupValues?.getOrNull(1)
                            ?.removeSuffix(".html").orEmpty()
                        "mango" -> Regex("/b/(\\d+)/").find(target)?.groupValues?.getOrNull(1).orEmpty()
                        else -> album.optString("qipu_id").ifBlank { id }
                    },
                    episodeCount = if (supplementary) 0 else album.optInt("itemTotalNumber"),
                    vipRequired = albumVip,
                    publishedAtMs = sortMetadata.publishedAtMs,
                    sizeBytes = sortMetadata.sizeBytes,
                    durationSeconds = NetworkSearchResultPolicy.parseDurationSeconds(
                        album.optJSONArray("videoinfos")?.optJSONObject(0)?.opt("timeLength")
                    ),
                    isOfficialCollection = !supplementary && album.optInt("itemTotalNumber") >= 2,
                    isSupplementary = supplementary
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
            val payload = NetworkSiteSearchAdapters.getJson(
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

    internal fun parseIqiyiEpisodes(payload: JSONObject, collectionId: String): List<NetworkEpisode> {
        val data = payload.optJSONObject("data") ?: return emptyList()
        val rows = data.optJSONArray("epsodelist") ?: data.optJSONArray("episodeList") ?: return emptyList()
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val title = clean(row.optString("name").ifBlank { row.optString("shortTitle") })
                val url = https(row.optString("playUrl")).substringBefore('#')
                if (title.isBlank() || title.contains("更多") || !url.startsWith("https://")) continue
                if (NetworkSearchResultPolicy.isSupplementaryResult(row, title)) continue
                val id = row.optString("tvId").ifBlank { url.substringBefore('?') }
                add(NetworkEpisode("iqiyi:$collectionId:$id", title, url, isVipEpisode(row), NetworkAccessMetadata.hasAccessClassification(row)))
            }
        }.distinctBy { it.pageUrl }
    }
}
