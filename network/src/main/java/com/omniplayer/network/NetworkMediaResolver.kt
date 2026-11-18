package com.omniplayer.network

import android.content.Context
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkSite
import java.net.URI

/** Infer adaptive-stream MIME from the path, even when a signed URL has a query string. */
internal fun networkMediaMimeType(url: String): String? {
    if (NetworkMediaCandidates.isYoukuManifest(url)) return androidx.media3.common.MimeTypes.APPLICATION_M3U8
    val path = runCatching { URI(url).path.orEmpty() }.getOrDefault("").lowercase()
    return when {
        path.endsWith(".m3u8") -> androidx.media3.common.MimeTypes.APPLICATION_M3U8
        path.endsWith(".mpd") -> androidx.media3.common.MimeTypes.APPLICATION_MPD
        else -> null
    }
}

sealed interface ResolvedMedia {
    /** Final extraction: exactly one playable video or an empty result with a reason. */
    sealed interface Extracted : ResolvedMedia

    data class Direct(val url: String, val headers: Map<String, String> = emptyMap()) : Extracted
    /** No playable address yet. The selected episode still needs the script and page parser. */
    data class NeedsScript(val pageUrl: String, val reason: String) : ResolvedMedia

    /** Extraction ended without a playable address. Show the reason in the native player. */
    data class Empty(val reason: String) : Extracted
}

/** Routes the selected episode through one VIP or normal-video processor. */
object NetworkMediaResolver {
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

    /** The page parser is asynchronous; only its final video or empty result reaches the player. */
    internal fun completeScriptExtraction(result: ScriptExtractionResult): ResolvedMedia.Extracted =
        NetworkNormalVideoProcessor.finishScriptExtraction(result)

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
