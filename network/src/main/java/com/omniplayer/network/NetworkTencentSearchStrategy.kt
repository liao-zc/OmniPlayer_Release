package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkVideo
import org.json.JSONObject

/** Owns Tencent search transport, request body, and pagination metadata. */
internal object NetworkTencentSearchStrategy {
    /** Single source of truth for this site's public search, episode and public-media rules. */
    internal val provider = NetworkSiteSearchAdapters.ProviderAdapter(
        search = ::searchPage,
        episodes = ::fetchEpisodes,
        publicMedia = { episode, _ -> resolvePublicMedia(episode) }
    )

    fun fetchEpisodes(video: NetworkVideo): NetworkSiteSearchAdapters.EpisodeLookup =
        NetworkSiteSearchAdapters.EpisodeLookup(NetworkSiteSearchAdapters.fetchTencentEpisodes(video))

    fun resolvePublicMedia(episode: NetworkEpisode): String =
        NetworkSiteSearchAdapters.resolveTencentPublicMedia(episode)

    internal fun searchBody(query: String, page: Int = 1): JSONObject =
        JSONObject().put("version", "26022601").put("clientType", 1).put("filterValue", "")
            .put("uuid", java.util.UUID.randomUUID().toString()).put("retry", 0).put("pagenum", page.coerceAtLeast(1) - 1)
            .put("pagesize", 30).put("queryFrom", 0).put("query", query).put("isneedQc", true)
            .put("featureList", org.json.JSONArray().put("DEFAULT_FEFEATURE").put("PC_SHORT_VIDEOS_WATERFALL")
                .put("PC_WANT_EPISODE_V2").put("PC_WANT_EPISODE").put("RECOMMEND_AI_QUERY"))

    fun searchPage(query: String, page: Int): NetworkSiteSearchAdapters.SearchPage {
        val connection = NetworkHttp.connect("https://pbaccess.video.qq.com/trpc.videosearch.mobile_search.MultiTerminalSearch/MbSearch?vversion_platform=2")
            .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
            .header("Referer", "https://v.qq.com/").header("Origin", "https://v.qq.com")
            .header("Content-Type", "application/json").ignoreContentType(true).timeout(20_000)
            .method(org.jsoup.Connection.Method.POST).requestBody(searchBody(query, page).toString()).execute()
        val payload = JSONObject(connection.body())
        val rows = payload.optJSONObject("data")?.optJSONObject("normalList")?.optJSONArray("itemList")?.length() ?: 0
        return NetworkSiteSearchAdapters.SearchPage(
            NetworkSiteSearchAdapters.parseTencent(payload),
            NetworkSiteSearchAdapters.hasNextSearchPage(payload, page, rows, 30)
        )
    }
}
