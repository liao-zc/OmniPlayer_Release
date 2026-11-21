package com.omniplayer.network

import com.omniplayer.network.model.NetworkVideo

/** Owns iQIYI search requests, page selection, and pagination metadata. */
internal object NetworkIqiyiSearchStrategy {
    /** Single source of truth for this site's public search and episode rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes
    )

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup =
        NetworkSiteSearchAdapters.EpisodeLookup(
            NetworkSiteSearchAdapters.fetchIqiyiEpisodes(video.episodeCollectionId)
        )

    internal fun searchApiUrl(query: String, page: Int = 1): String =
        "https://mesh.if.iqiyi.com/portal/lw/search/homePage?key=${NetworkSiteSearchAdapters.encodeQuery(query)}&page=${page.coerceAtLeast(1)}&pageNo=${page.coerceAtLeast(1)}"

    fun searchPage(query: String, page: Int): NetworkSiteSearchAdapters.SearchPage {
        val payload = NetworkSiteSearchAdapters.getJson(searchApiUrl(query, page))
        val rows = payload.optJSONObject("data")?.optJSONArray("docinfos")?.length() ?: 0
        val results = NetworkSiteSearchAdapters.parseIqiyi(payload)
        return NetworkSiteSearchAdapters.SearchPage(
            results,
            NetworkSiteSearchAdapters.hasNextSearchPage(payload, page, rows, 20)
        )
    }
}
