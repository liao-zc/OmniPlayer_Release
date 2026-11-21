package com.omniplayer.network

import com.omniplayer.network.model.NetworkVideo

/** Owns Mango search API, same-site HTML fallback, and pagination. */
internal object NetworkMangoSearchStrategy {
    /** Single source of truth for this site's public search and episode rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes
    )

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup =
        NetworkSiteSearchAdapters.EpisodeLookup(NetworkSiteSearchAdapters.fetchMangoEpisodes(video))

    internal fun searchApiUrl(query: String, page: Int = 1): String =
        "https://mobileso.bz.mgtv.com/pc/search/v1?q=${NetworkSiteSearchAdapters.encodeQuery(query)}&pn=${page.coerceAtLeast(1)}&pc=10&uid=&corr=0"

    fun searchPage(query: String, page: Int): NetworkSiteSearchAdapters.SearchPage {
        val searchPageUrl = "https://so.mgtv.com/so?k=${NetworkSiteSearchAdapters.encodeQuery(query)}&page=${page.coerceAtLeast(1)}"
        val payload = runCatching { NetworkSiteSearchAdapters.getJson(searchApiUrl(query, page), searchPageUrl) }
            .onFailure { NetworkDiagnostics.warn("NetworkSearchMango", "public search API unavailable; trying the official search page", it) }
            .getOrNull()
        val apiResults = payload?.let(NetworkSiteSearchAdapters::parseMango).orEmpty()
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
}
