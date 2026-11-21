package com.omniplayer.network

import com.omniplayer.network.model.NetworkVideo

/** Owns Youku search requests, provider filtering, and page metadata. */
internal object NetworkYoukuSearchStrategy {
    /** Single source of truth for this site's public search, episode and public-media rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes,
        publicMedia = ::resolvePublicMedia
    )

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup =
        NetworkSiteSearchAdapters.fetchYoukuEpisodeLookup(video)

    fun resolvePublicMedia(
        episode: com.omniplayer.network.model.NetworkEpisode,
        document: org.jsoup.nodes.Document?
    ): String = document?.let {
        NetworkSiteSearchAdapters.resolveYoukuPublicMedia(episode.pageUrl, it)
    }.orEmpty()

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
        val apiResults = NetworkSiteSearchAdapters.selectProviderSearchResults("youku", NetworkSiteSearchAdapters.parseYouku(searchPayload))
        NetworkDiagnostics.info("NetworkSearchYouku", "query=$query cards=${cards?.length() ?: 0} owned=$ownedCardCount parsed=${apiResults.size}")
        val apiHasNext = NetworkSiteSearchAdapters.hasNextSearchPage(searchPayload, page, cards?.length() ?: 0, 20)
        if (apiResults.any { it.episodes.isNotEmpty() }) return NetworkSiteSearchAdapters.SearchPage(apiResults, apiHasNext)

        // The official API can omit selectable episodes on variety/music cards.
        val htmlResults = sequenceOf(searchUrl, "https://www.youku.com/search_video/q_$encoded")
            .mapNotNull { url ->
                runCatching {
                    val document = NetworkHttp.connect(url)
                        .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36")
                        .header("Referer", "https://www.youku.com/")
                        .header("Accept-Language", "zh-CN,zh;q=0.9")
                        .timeout(20_000).followRedirects(true).get()
                    NetworkSiteSearchAdapters.parseYoukuSearchFallback(document, url)
                }.onFailure {
                    NetworkDiagnostics.warn("NetworkSearchYouku", "official HTML search fallback failed for ${url.substringBefore('?')}", it)
                }.getOrNull()?.takeIf(List<NetworkVideo>::isNotEmpty)
            }.firstOrNull().orEmpty()
        val results = NetworkSiteSearchAdapters.selectProviderSearchResults("youku", apiResults + htmlResults)
        return NetworkSiteSearchAdapters.SearchPage(results, apiHasNext)
    }
}
