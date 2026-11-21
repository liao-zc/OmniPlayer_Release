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

internal fun networkResolutionDeadlineMs(
    needsScriptFirst: Boolean,
    fallbackStarted: Boolean,
    fallbackRouteCount: Int
): Long {
    if (!needsScriptFirst && !fallbackStarted) return 150_000L
    val routeCount = fallbackRouteCount.coerceAtLeast(1)
    // Site script gets 4s plus 1s load grace; each parser gets 2.2s to load
    // and 1.3s to expose media before the next enabled route starts.
    return (5_000L + routeCount * 3_500L + 5_000L).coerceAtMost(150_000L)
}

sealed interface ResolvedMedia {
    /** Final extraction: exactly one playable video or an empty result with a reason. */
    sealed interface Extracted : ResolvedMedia

    data class Direct(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val sourceId: String = "",
        val sourceName: String = "",
        val attemptNumber: Int = 0,
        val mimeType: String = "",
        val drmConfiguration: NetworkDrmConfiguration? = null,
        val secondaryAudioUrl: String = ""
    ) : Extracted
    /** No playable address yet. The selected episode still needs the shared script and page parser. */
    data class NeedsScript(val pageUrl: String, val reason: String) : ResolvedMedia

    /** Extraction ended without a playable address. Show the reason in the native player. */
    data class Empty(val reason: String) : Extracted
}

/** Routes every episode through the same extraction and native playback pipeline. */
object NetworkMediaResolver {
    suspend fun resolve(
        context: Context,
        site: NetworkSite,
        episode: NetworkEpisode,
        seriesTitle: String
    ): ResolvedMedia {
        return NetworkNormalVideoProcessor.processNormalVideo(context, site, episode, seriesTitle)
    }

    /** The page parser is asynchronous; only its final video or empty result reaches the player. */
    internal fun completeScriptExtraction(result: ScriptExtractionResult): ResolvedMedia.Extracted =
        NetworkNormalVideoProcessor.finishScriptExtraction(result)

    internal fun classifyResolution(
        site: NetworkSite,
        episode: NetworkEpisode,
        resolution: EpisodeMediaResolution
    ): ResolvedMedia = NetworkNormalVideoProcessor.classifyResolution(site, episode, resolution)

    internal fun isSelectedProviderPage(site: NetworkSite, pageUrl: String): Boolean =
        NetworkNormalVideoProcessor.isSelectedProviderPage(site, pageUrl)
}
