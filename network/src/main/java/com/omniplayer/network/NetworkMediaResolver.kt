package com.omniplayer.network

import android.content.Context
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkSite
import java.net.URI

/** Infer adaptive-stream MIME from the path, even when a signed URL has a query string. */
internal fun networkMediaMimeType(url: String): String? {
    val path = runCatching { URI(url).path.orEmpty() }.getOrDefault("").lowercase()
    return when {
        path.endsWith(".m3u8") -> androidx.media3.common.MimeTypes.APPLICATION_M3U8
        path.endsWith(".mpd") -> androidx.media3.common.MimeTypes.APPLICATION_MPD
        else -> null
    }
}

sealed interface ResolvedMedia {
    data class Direct(val url: String, val headers: Map<String, String> = emptyMap()) : ResolvedMedia
    data class Unavailable(val pageUrl: String, val reason: String) : ResolvedMedia
    data class Restricted(val reason: String) : ResolvedMedia
}

/** Routes the selected episode through one VIP or normal-video processor. */
object NetworkMediaResolver {
    suspend fun resolve(site: NetworkSite, episode: NetworkEpisode): ResolvedMedia {
        val isVipVideo = NetworkVipVideoProcessor.isVipVideo(episode)
        return if (isVipVideo) NetworkVipVideoProcessor.processVipVideo()
        else NetworkNormalVideoProcessor.processNormalVideo(site, episode)
    }

    suspend fun resolve(
        context: Context,
        site: NetworkSite,
        episode: NetworkEpisode,
        seriesTitle: String
    ): ResolvedMedia {
        val isVipVideo = NetworkVipVideoProcessor.isVipVideo(episode)
        return if (isVipVideo) NetworkVipVideoProcessor.processVipVideo()
        else NetworkNormalVideoProcessor.processNormalVideo(context, site, episode, seriesTitle)
    }

    internal fun classifyResolution(
        site: NetworkSite,
        episode: NetworkEpisode,
        resolution: EpisodeMediaResolution
    ): ResolvedMedia =
        if (NetworkVipVideoProcessor.isVipVideo(episode)) NetworkVipVideoProcessor.processVipVideo()
        else NetworkNormalVideoProcessor.classifyResolution(site, episode, resolution)

    internal fun isSelectedProviderPage(site: NetworkSite, pageUrl: String): Boolean =
        NetworkNormalVideoProcessor.isSelectedProviderPage(site, pageUrl)
}
