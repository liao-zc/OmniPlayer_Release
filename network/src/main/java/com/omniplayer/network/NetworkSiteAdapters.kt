package com.omniplayer.network

/** One episode entry from a site's public detail page. [pageUrl] can be an episode page or a public media URL. */
data class NetworkEpisode(
    val id: String,
    val title: String,
    val pageUrl: String
)

data class NetworkEpisodeGroup(val title: String, val episodes: List<NetworkEpisode>)

data class NetworkDetail(
    val video: NetworkVideo,
    val description: String,
    val groups: List<NetworkEpisodeGroup>
) {
    val episodes: List<NetworkEpisode> get() = groups.flatMap { it.episodes }
}

/** Site-specific DOM rules. Each built-in website can evolve independently; custom sites use the generic rules. */
internal data class NetworkSiteRules(
    val searchCards: String,
    val titleSelectors: String,
    val posterSelectors: String,
    val detailTitleSelectors: String,
    val descriptionSelectors: String,
    val episodeSelectors: String,
    val episodeTitleSelectors: String,
    val mediaSelectors: String
)

internal object NetworkSiteAdapters {
    private val commonEpisodes = "[class*=episode] a[href], [class*=play-list] a[href], [class*=playlist] a[href], [class*=playlist] li a[href], [class*=series] a[href]"
    private val commonMedia = "video[src], video source[src], source[src], meta[property=og:video][content], meta[property=og:video:url][content], meta[name=twitter:player:stream][content]"
    private val generic = NetworkSiteRules(
        searchCards = "article, [class*=video-card], [class*=video-item], [class*=search-item], [class*=result-item], [data-video-id]",
        titleSelectors = "[class*=title], h1, h2, h3, img[alt], a[title], a[aria-label]",
        posterSelectors = "img[src], img[data-src], img[data-original]",
        detailTitleSelectors = "h1, [class*=detail-title], [class*=video-title], [class*=title]",
        descriptionSelectors = "meta[name=description], meta[property=og:description], [class*=description], [class*=intro]",
        episodeSelectors = commonEpisodes,
        episodeTitleSelectors = "[title], [class*=title], a",
        mediaSelectors = commonMedia
    )

    private val rules = mapOf(
        "iqiyi" to generic.copy(
            searchCards = ".qy-mod-li, .qy-mod-cover, .qy-mod-list li, .result-item, article",
            titleSelectors = ".qy-mod-cover-title, .qy-mod-link, [class*=title], h2, img[alt], a[title]",
            posterSelectors = ".qy-mod-cover img, img[data-src], img[data-original], img[src]",
            detailTitleSelectors = ".qy-anc-title, .album-title, h1, [class*=title]",
            episodeSelectors = ".qy-episode a[href], .episode-item a[href], .qy-mod-episode a[href], $commonEpisodes",
            mediaSelectors = "video[src], video source[src], .iqp-playbox video[src], $commonMedia"
        ),
        "tencent" to generic.copy(
            searchCards = ".result_item, .list_item, .mod_result, .video_item, [class*=result-item], article",
            titleSelectors = ".result_title, .figure_title, [class*=title], h2, img[alt], a[title]",
            posterSelectors = ".figure img, .result_pic img, img[data-src], img[src]",
            detailTitleSelectors = ".video_title, .player-title, h1, [class*=title]",
            episodeSelectors = ".episode_list a[href], .mod_episode a[href], .playlist a[href], $commonEpisodes",
            mediaSelectors = "video[src], video source[src], .txp_video_container video[src], $commonMedia"
        ),
        "youku" to generic.copy(
            searchCards = ".yk-col4, .v_link, .video-item, .search-list li, [class*=video-card], article",
            titleSelectors = ".title, .video-title, [class*=title], h2, img[alt], a[title]",
            posterSelectors = ".p-thumb img, .video-cover img, img[data-src], img[src]",
            detailTitleSelectors = ".title, .video-title, h1, [class*=title]",
            episodeSelectors = ".anthology-content a[href], .episode-list a[href], .episode-item a[href], $commonEpisodes",
            mediaSelectors = "video[src], video source[src], .yk-player video[src], $commonMedia"
        ),
        "mango" to generic.copy(
            searchCards = ".m-search-card, .m-search-list li, .search-list li, [class*=video-card], article",
            titleSelectors = ".card-title, .title, [class*=title], h2, img[alt], a[title]",
            posterSelectors = ".card-pic img, .m-search-card img, img[data-src], img[src]",
            detailTitleSelectors = ".m-video-info h1, .video-title, h1, [class*=title]",
            episodeSelectors = ".episode-list a[href], .episode-box a[href], .m-video-series a[href], $commonEpisodes",
            mediaSelectors = "video[src], video source[src], .mgtv-player video[src], $commonMedia"
        ),
        "bilibili" to generic.copy(
            searchCards = ".bili-video-card, .video-item, .video-list .video, .video-list .item, [class*=video-card]",
            titleSelectors = ".bili-video-card__info--tit, .title, [class*=title], h3, img[alt], a[title]",
            posterSelectors = ".bili-video-card__image img, .cover img, img[data-src], img[src]",
            detailTitleSelectors = ".video-info-title, .media-title, h1, [class*=title]",
            episodeSelectors = "#multi_page a[href], .video-pod__list a[href], .list-box a[href], $commonEpisodes",
            mediaSelectors = "video[src], video source[src], .bpx-player-video-wrap video[src], $commonMedia"
        ),
        "1905" to generic.copy(
            searchCards = ".search-result-item, .search-list li, .video-item, [class*=result] article, article",
            titleSelectors = ".video-name, .title, [class*=title], h2, img[alt], a[title]",
            posterSelectors = ".poster img, .cover img, img[data-src], img[src]",
            detailTitleSelectors = ".movie-title, .video-title, h1, [class*=title]",
            episodeSelectors = ".episode-list a[href], .video-list a[href], .play-list a[href], $commonEpisodes",
            mediaSelectors = "video[src], video source[src], .player video[src], $commonMedia"
        ),
        "ixigua" to generic.copy(
            searchCards = ".search-result-card, .video-card, .search-list-item, [class*=video-card], article",
            titleSelectors = ".search-result-card__title, .title, [class*=title], h2, img[alt], a[title]",
            posterSelectors = ".video-card img, img[data-src], img[data-original], img[src]",
            detailTitleSelectors = ".video-title, h1, [class*=title]",
            episodeSelectors = ".episode-list a[href], .video-list a[href], $commonEpisodes",
            mediaSelectors = "video[src], video source[src], .xgplayer video[src], $commonMedia"
        )
    )

    fun forSite(siteId: String): NetworkSiteRules = rules[siteId.lowercase()] ?: generic
    fun builtInSiteIds(): Set<String> = rules.keys
}
