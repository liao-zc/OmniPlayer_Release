package com.omniplayer.network.model

/** One search hit shown in the manual picker when several works match. */
data class CloudChoice(val id: String, val name: String, val subtitle: String)

internal data class CloudWork(val id: String, val name: String, val score: Int = 0, val poster: String = "")
data class CloudEpisode(val name: String, val url: String)
internal data class CloudPlaybackGroup(val name: String, val episodes: List<CloudEpisode>)
internal data class CloudRecord(
    val id: String,
    val year: String,
    val typeName: String,
    val remarks: String,
    val playbackGroups: List<CloudPlaybackGroup>
) {
    val episodes: List<CloudEpisode> get() = playbackGroups.firstOrNull()?.episodes.orEmpty()
}
