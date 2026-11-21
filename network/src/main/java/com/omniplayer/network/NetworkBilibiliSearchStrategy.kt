package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkVideo

/** Owns Bilibili media and video search endpoints and page merging. */
internal object NetworkBilibiliSearchStrategy {
    /** Single source of truth for this site's public search, episode and public-media rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes,
        publicMedia = { episode, _ -> resolvePublicMedia(episode) }
    )

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup =
        NetworkSiteSearchAdapters.EpisodeLookup(NetworkSiteSearchAdapters.fetchBilibiliEpisodes(video))

    fun resolvePublicMedia(episode: NetworkEpisode): String =
        NetworkSiteSearchAdapters.resolveBilibiliPublicMedia(episode)

    internal fun mediaSearchApiUrl(query: String, page: Int = 1): String =
        "https://api.bilibili.com/x/web-interface/search/type?search_type=media_bangumi&page=${page.coerceAtLeast(1)}&keyword=${NetworkSiteSearchAdapters.encodeQuery(query)}"

    internal fun videoSearchApiUrl(query: String, page: Int = 1): String =
        "https://api.bilibili.com/x/web-interface/search/all/v2?keyword=${NetworkSiteSearchAdapters.encodeQuery(query)}&page=${page.coerceAtLeast(1)}"

    fun searchPage(query: String, page: Int): NetworkSiteSearchAdapters.SearchPage {
        val referer = "https://www.bilibili.com/"
        val mediaPayload = runCatching { NetworkSiteSearchAdapters.getJson(mediaSearchApiUrl(query, page), referer) }.getOrNull()
        val allPayload = runCatching { NetworkSiteSearchAdapters.getJson(videoSearchApiUrl(query, page), referer) }.getOrNull()
        val media = mediaPayload?.let(NetworkSiteSearchAdapters::parseBilibiliMediaSearch).orEmpty()
        val all = allPayload?.let(NetworkSiteSearchAdapters::parseBilibili).orEmpty()
        val results = (media + all).distinctBy { it.url }
        val hasNext = listOfNotNull(mediaPayload, allPayload).any { payload ->
            val count = payload.optJSONObject("data")?.optJSONArray("result")?.length()
                ?: payload.optJSONObject("data")?.optJSONArray("items")?.length() ?: 0
            NetworkSiteSearchAdapters.hasNextSearchPage(payload, page, count, 20)
        }
        return NetworkSiteSearchAdapters.SearchPage(results, hasNext)
    }
}
