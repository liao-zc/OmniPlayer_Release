package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface ResolvedMedia {
    data class Direct(val url: String, val headers: Map<String, String> = emptyMap()) : ResolvedMedia
    data class WebPage(val url: String) : ResolvedMedia
}

/** Resolves only a provider's selected public episode; it never substitutes third-party parser results. */
object NetworkMediaResolver {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    suspend fun resolve(site: NetworkSite, episode: NetworkEpisode): ResolvedMedia? = withContext(Dispatchers.IO) {
        if (episode.vipRequired || NetworkCatalog.isVipRequired(episode.title)) return@withContext null

        val mediaUrl = runCatching { NetworkCatalog.resolveEpisodeMedia(site, episode) }
            .getOrDefault("")
        if (NetworkCatalog.isPublicDirectMedia(mediaUrl)) {
            return@withContext ResolvedMedia.Direct(
                url = mediaUrl,
                headers = mapOf("User-Agent" to USER_AGENT, "Referer" to episode.pageUrl)
            )
        }

        // The official episode page may expose a public stream only after its
        // own player starts. The in-app WebView observes that stream and hands
        // it to Media3. Login, VIP, DRM, and app-only pages are not bypassed.
        episode.pageUrl
            .takeIf { it.startsWith("https://", ignoreCase = true) }
            ?.let(ResolvedMedia::WebPage)
    }
}
