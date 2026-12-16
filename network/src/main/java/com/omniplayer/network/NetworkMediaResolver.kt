package com.omniplayer.network

import android.content.Context
import android.content.Intent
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
    // Site script gets 5s. Each parser gets 3.5s to load and 3.5s to expose media.
    return (10_000L + routeCount * 7_000L).coerceAtMost(150_000L)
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
        val secondaryAudioUrl: String = "",
        val providerSiteId: String = "",
        val providerEpisodeUrl: String = ""
    ) : Extracted
    /** No playable address yet. The selected episode still needs the shared script and page parser. */
    data class NeedsScript(val pageUrl: String, val reason: String, val providerSiteId: String = "") : ResolvedMedia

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

fun networkResolvedMediaPlayerIntent(
    context: Context,
    site: NetworkSite,
    episode: NetworkEpisode,
    seriesTitle: String,
    episodes: List<NetworkEpisode>,
    poster: String,
    media: ResolvedMedia.Direct
): Intent {
    val sourceLabel = media.sourceName.takeIf(String::isNotBlank)?.let { name ->
        NetworkParseSources.lineLabel((media.attemptNumber - 1).coerceAtLeast(0), name)
    }.orEmpty()
    val playbackSite = NetworkSites.defaults.firstOrNull { it.id == media.providerSiteId } ?: site
    return Intent(context, NetworkPlayerActivity::class.java)
        .putExtra(NetworkPlayerActivity.EXTRA_URL, media.url)
        .putExtra(NetworkPlayerActivity.EXTRA_TITLE, NetworkEpisodeDisplay.title(seriesTitle, episode, preferSelectedSeries = site.id == "wsyzy"))
        .putExtra(NetworkPlayerActivity.EXTRA_SERIES_TITLE, seriesTitle)
        .putExtra(NetworkPlayerActivity.EXTRA_SITE, playbackSite.name)
        .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, playbackSite.id)
        .putExtra(NetworkPlayerActivity.EXTRA_REFERER, media.headers["Referer"] ?: episode.pageUrl)
        .putExtra(NetworkPlayerActivity.EXTRA_USER_AGENT, media.headers["User-Agent"].orEmpty())
        .putExtra(NetworkPlayerActivity.EXTRA_COOKIE, media.headers["Cookie"].orEmpty())
        .putExtra(NetworkPlayerActivity.EXTRA_ORIGIN, media.headers["Origin"].orEmpty())
        .putExtra(NetworkPlayerActivity.EXTRA_HTTP_HOST, media.headers["Host"].orEmpty())
        .putExtra(NetworkPlayerActivity.EXTRA_POSTER, poster)
        .putExtra(NetworkPlayerActivity.EXTRA_EPISODES, NetworkEpisodeJson.encode(episodes))
        .putExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
        .putExtra(NetworkPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, media.providerEpisodeUrl.ifBlank { episode.pageUrl })
        .putExtra(NetworkPlayerActivity.EXTRA_PARSE_SOURCE_ID, media.sourceId)
        .putExtra(NetworkPlayerActivity.EXTRA_PARSE_SOURCE_NAME, media.sourceName)
        .putExtra(NetworkPlayerActivity.EXTRA_PARSE_ATTEMPT, media.attemptNumber)
        .putExtra(NetworkPlayerActivity.EXTRA_PARSE_SOURCE_LABEL, sourceLabel)
        .putExtra(NetworkPlayerActivity.EXTRA_SECONDARY_AUDIO_URL, media.secondaryAudioUrl)
        .putStringArrayListExtra(
            NetworkPlayerActivity.EXTRA_FALLBACK_URLS,
            ArrayList(NetworkParseSources.fallbackWebPages(
                context,
                media.providerEpisodeUrl.ifBlank { episode.pageUrl },
                media.providerSiteId.ifBlank { site.id }
            ))
        )
}
