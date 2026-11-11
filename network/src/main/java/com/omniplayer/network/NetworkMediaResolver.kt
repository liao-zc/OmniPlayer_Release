package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    data class WebPage(val url: String) : ResolvedMedia
    data class Restricted(val reason: String) : ResolvedMedia
}

/** Resolves only the selected provider's selected episode and public media. */
object NetworkMediaResolver {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    suspend fun resolve(site: NetworkSite, episode: NetworkEpisode): ResolvedMedia? =
        withContext(Dispatchers.IO) {
            if (episode.vipRequired || NetworkCatalog.isVipRequired(episode.title)) {
                return@withContext null
            }

            val resolution = runCatching { NetworkCatalog.resolveEpisodeMediaResult(site, episode) }
                .getOrDefault(EpisodeMediaResolution())
            if (resolution.accessRestriction.isNotBlank()) {
                return@withContext ResolvedMedia.Restricted(resolution.accessRestriction)
            }
            val mediaUrl = resolution.mediaUrl
            if (NetworkCatalog.isPublicDirectMedia(mediaUrl)) {
                return@withContext ResolvedMedia.Direct(
                    url = mediaUrl,
                    headers = mapOf("User-Agent" to USER_AGENT, "Referer" to episode.pageUrl)
                )
            }

            episode.pageUrl.takeIf { isSelectedProviderPage(site, it) }
                ?.let(ResolvedMedia::WebPage)
        }

    internal fun isSelectedProviderPage(site: NetworkSite, pageUrl: String): Boolean = runCatching {
        val page = URI(pageUrl)
        val home = URI(site.homepage)
        val pageHost = page.host?.lowercase().orEmpty().removePrefix("www.")
        val homeHost = home.host?.lowercase().orEmpty().removePrefix("www.")
        page.scheme.equals("https", ignoreCase = true) && homeHost.isNotBlank() &&
            (pageHost == homeHost || pageHost.endsWith(".$homeHost"))
    }.getOrDefault(false)
}
