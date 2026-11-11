package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI

sealed interface ResolvedMedia {
    data class Direct(val url: String, val headers: Map<String, String> = emptyMap()) : ResolvedMedia
    data class WebPage(val url: String) : ResolvedMedia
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

            val mediaUrl = runCatching { NetworkCatalog.resolveEpisodeMedia(site, episode) }
                .getOrDefault("")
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
