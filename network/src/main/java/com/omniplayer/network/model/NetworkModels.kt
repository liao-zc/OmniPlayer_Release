package com.omniplayer.network.model

import java.net.URLEncoder

data class NetworkVideo(
    val id: String,
    val title: String,
    val url: String,
    val poster: String = "",
    val description: String = "",
    val mediaUrl: String = "",
    val episodeCount: Int = 0,
    val siteId: String = "",
    val episodes: List<NetworkEpisode> = emptyList(),
    val episodeCollectionId: String = "",
    /** The provider's search card marks this whole title as member-only. */
    val vipRequired: Boolean = false,
    val publishedAtMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val isSupplementary: Boolean = false,
    /** Length of this search card's own video in seconds; 0 when the provider does not expose it. */
    val durationSeconds: Long = 0L,
    /** Card comes from the provider's official season/album block rather than the clip feed. */
    val isOfficialCollection: Boolean = false,
    /** Provider whose search results produced this card; siteId owns its actual playback page. */
    val searchSiteId: String = ""
)

data class NetworkSite(
    val id: String,
    val name: String,
    val homepage: String,
    val searchTemplate: String,
    val enabled: Boolean = true,
    val searchAdapter: String = "generic",
    val parserKinds: List<String> = emptyList(),
    val parserChoicePrefix: String = "",
    val preferredParserIds: List<String> = emptyList(),
    val defaultSelected: Boolean = false
) {
    fun searchUrl(query: String): String = searchUrl(query, 1)

    fun searchUrl(query: String, page: Int): String {
        val requestedPage = page.coerceAtLeast(1)
        val encodedUrl = searchTemplate.replace(
        "{query}",
        URLEncoder.encode(query, Charsets.UTF_8.name())
            .replace("+", "%20")
            .replace("%21", "!")
            .replace("%27", "'")
            .replace("%28", "(")
            .replace("%29", ")")
            .replace("%7E", "~")
        )
        val templateHasPage = "{page}" in encodedUrl
        val withTemplatePage = encodedUrl.replace("{page}", requestedPage.toString())
        if (templateHasPage) return withTemplatePage

        val fragmentIndex = withTemplatePage.indexOf('#')
        val baseUrl = withTemplatePage.substringBefore('#')
        val fragment = if (fragmentIndex >= 0) withTemplatePage.substring(fragmentIndex) else ""
        val existingPage = Regex("([?&]page=)[^&#]*", RegexOption.IGNORE_CASE)
        if (existingPage.containsMatchIn(baseUrl)) {
            return existingPage.replace(baseUrl) { "${it.groupValues[1]}$requestedPage" } + fragment
        }
        if (requestedPage == 1) return withTemplatePage
        val separator = if ('?' in baseUrl) '&' else '?'
        return "$baseUrl${separator}page=$requestedPage$fragment"
    }
}

data class NetworkSearchPage(
    val videos: List<NetworkVideo>,
    val page: Int,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
    val nextPageUrl: String = ""
)

/** Prevents a slower earlier search page from replacing a newer user request. */
internal class NetworkSearchRequestTracker {
    private var generation = 0L

    @Synchronized
    fun begin(): Long = ++generation

    @Synchronized
    fun isCurrent(request: Long): Boolean = request == generation
}

data class NetworkEpisode(
    val id: String,
    val title: String,
    val pageUrl: String,
    /** The provider marks this episode as paid/member-only; the official page URL remains usable. */
    val vipRequired: Boolean = false,
    /** True when provider supplied an access field, including an explicit free value. */
    val accessClassified: Boolean = false
)

data class NetworkEpisodeGroup(val title: String, val episodes: List<NetworkEpisode>)

data class NetworkDetail(
    val video: NetworkVideo,
    val description: String,
    val groups: List<NetworkEpisodeGroup>,
    val accessRestriction: String = ""
) {
    val episodes: List<NetworkEpisode> get() = groups.flatMap { it.episodes }
}

data class NetworkRecord(
    val id: String,
    val title: String,
    val url: String,
    val siteName: String,
    val poster: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAt: Long = System.currentTimeMillis()
)
