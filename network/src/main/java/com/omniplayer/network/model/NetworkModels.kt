package com.omniplayer.network.model

import android.net.Uri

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
    val vipRequired: Boolean = false
)

data class NetworkSite(
    val id: String,
    val name: String,
    val homepage: String,
    val searchTemplate: String,
    val enabled: Boolean = true
) {
    fun searchUrl(query: String): String = searchTemplate.replace(
        "{query}", Uri.encode(query).replace("+", "%20")
    )
}

data class NetworkEpisode(
    val id: String,
    val title: String,
    val pageUrl: String,
    /** The provider marks this episode as paid/member-only; the official page URL remains usable. */
    val vipRequired: Boolean = false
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
