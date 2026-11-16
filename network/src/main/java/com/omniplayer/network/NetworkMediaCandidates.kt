package com.omniplayer.network

import java.net.URI

/** Select complete public media resources from an actively playing provider page. */
internal object NetworkMediaCandidates {
    private val manifestExtensions = setOf("m3u8", "mpd")
    private val progressiveExtensions = setOf("mp4", "m4v", "webm", "mov", "mkv", "avi", "flv", "ogv", "3gp")
    private val segmentExtensions = setOf("ts", "m4s", "m4a", "aac", "mp3", "ogg", "opus", "ac3", "ec3", "wav", "flac")

    fun isPlaybackTraffic(raw: String): Boolean {
        if (isPublicMedia(raw)) return true
        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) return false
        val extension = uri.path.orEmpty().substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return extension in segmentExtensions
    }

    fun select(activeVideoUrl: String?, resourceUrls: Iterable<String>): List<String> {
        val active = activeVideoUrl?.takeIf(::isPublicMedia)
        val resources = resourceUrls.asSequence()
            .filter(::isPublicMedia)
            .distinct()
            .sortedBy(::priority)
            .toList()
        return (listOfNotNull(active) + resources).distinct()
    }

    fun isPublicMedia(raw: String): Boolean {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) return false
        val extension = uri.path.orEmpty().substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return extension in manifestExtensions || extension in progressiveExtensions
    }

    private fun priority(raw: String): Int {
        val extension = URI(raw).path.orEmpty().substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return when {
            extension in manifestExtensions -> 0
            extension in progressiveExtensions -> 1
            else -> 2
        }
    }
}
