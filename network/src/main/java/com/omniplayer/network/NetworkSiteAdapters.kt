package com.omniplayer.network

import com.omniplayer.network.model.*

import org.json.JSONArray
import org.json.JSONObject

/** One episode entry from a site's public detail page. [pageUrl] can be an episode page or a public media URL. */
internal object NetworkEpisodeJson {
    fun encode(episodes: List<NetworkEpisode>): String = JSONArray().apply {
        episodes.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.pageUrl).put("vipRequired", it.vipRequired).put("accessClassified", it.accessClassified)) }
    }.toString()

    fun decode(value: String?): List<NetworkEpisode> = runCatching {
        val array = JSONArray(value.orEmpty())
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id")
            val title = item.optString("title")
            val url = item.optString("url")
            if (id.isBlank() || title.isBlank() || !url.startsWith("https://")) null else NetworkEpisode(
                id, title, url, item.optBoolean("vipRequired", false), item.optBoolean("accessClassified", false)
            )
        }
    }.getOrDefault(emptyList())
}

/** 各站点共用的剧集与媒体选择器；站点专用选择器位于对应的 NetworkSearchStrategy_<站点名>。 */
internal const val NETWORK_COMMON_EPISODE_SELECTORS =
    "[class*=episode] a[href], [class*=play-list] a[href], [class*=playlist] a[href], [class*=playlist] li a[href], [class*=series] a[href]"
internal const val NETWORK_COMMON_MEDIA_SELECTORS =
    "video[src], video source[src], source[src], meta[property=og:video][content], meta[property=og:video:url][content], meta[name=twitter:player:stream][content]"

private const val GENERIC_SEARCH_CARDS =
    "article, [class*=video-card], [class*=video-item], [class*=search-item], [class*=result-item], [data-video-id]"
private const val GENERIC_TITLE_SELECTORS = "[class*=title], h1, h2, h3, img[alt], a[title], a[aria-label]"
private const val GENERIC_POSTER_SELECTORS = "img[src], img[data-src], img[data-original]"
private const val GENERIC_DETAIL_TITLE_SELECTORS = "h1, [class*=detail-title], [class*=video-title], [class*=title]"
private const val GENERIC_DESCRIPTION_SELECTORS =
    "meta[name=description], meta[property=og:description], [class*=description], [class*=intro]"
private const val GENERIC_EPISODE_TITLE_SELECTORS = "[title], [class*=title], a"

/** Site-specific DOM rules. Each built-in website owns its rules in NetworkSearchStrategy_<站点名>. */
internal data class NetworkSiteRules(
    val searchCards: String = GENERIC_SEARCH_CARDS,
    val titleSelectors: String = GENERIC_TITLE_SELECTORS,
    val posterSelectors: String = GENERIC_POSTER_SELECTORS,
    val detailTitleSelectors: String = GENERIC_DETAIL_TITLE_SELECTORS,
    val descriptionSelectors: String = GENERIC_DESCRIPTION_SELECTORS,
    val episodeSelectors: String = NETWORK_COMMON_EPISODE_SELECTORS,
    val episodeTitleSelectors: String = GENERIC_EPISODE_TITLE_SELECTORS,
    val mediaSelectors: String = NETWORK_COMMON_MEDIA_SELECTORS
)

internal object NetworkSiteAdapters {
    private val generic = NetworkSiteRules()

    private val rules by lazy {
        mapOf(
            "iqiyi" to NetworkSearchStrategy_Iqiyi.siteRules,
            "tencent" to NetworkSearchStrategy_Tencent.siteRules,
            "youku" to NetworkSearchStrategy_Youku.siteRules,
            "mango" to NetworkSearchStrategy_Mango.siteRules,
            "bilibili" to NetworkSearchStrategy_Bilibili.siteRules
        )
    }

    fun forSite(siteId: String): NetworkSiteRules = rules[siteId.lowercase()] ?: generic
    fun builtInSiteIds(): Set<String> = rules.keys
}