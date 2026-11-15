package com.omniplayer.network

import android.content.Context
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
    data class Unavailable(val pageUrl: String, val reason: String) : ResolvedMedia
    data class Restricted(val reason: String) : ResolvedMedia
}

/** Resolves only the selected provider's selected episode and public media. */
object NetworkMediaResolver {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    suspend fun resolve(site: NetworkSite, episode: NetworkEpisode): ResolvedMedia =
        withContext(Dispatchers.IO) { resolveOfficial(site, episode) }

    /** Resolve site media first, then use an enabled cloud source for a unique public episode match. */
    suspend fun resolve(
        context: Context,
        site: NetworkSite,
        episode: NetworkEpisode,
        seriesTitle: String
    ): ResolvedMedia {
        val official = resolve(site, episode)
        if (official !is ResolvedMedia.Unavailable) return official

        return withContext(Dispatchers.IO) {
            val enabledSources = NetworkParseSources.enabled(context)
            val targetEpisode = NetworkCloudLibrary.currentEpisodeNumber(episode.pageUrl, episode.title)
            if (targetEpisode > 0 && enabledSources.any { it.kind == ParseKind.CLOUD }) {
                val cloudEpisode = runCatching {
                    NetworkCloudLibrary.findEpisode(seriesTitle, targetEpisode)
                }.getOrNull()
                if (cloudEpisode != null &&
                    !NetworkCatalog.isVipRequired(cloudEpisode.name) &&
                    NetworkCloudLibrary.currentEpisodeNumber(cloudEpisode.url, cloudEpisode.name) == targetEpisode &&
                    NetworkCatalog.isPublicDirectMedia(cloudEpisode.url)
                ) {
                    return@withContext ResolvedMedia.Direct(
                        cloudEpisode.url,
                        NetworkCloudLibrary.mediaHeaders() + ("Referer" to episode.pageUrl)
                    )
                }
            }

            val fallbackPage = NetworkParseSources.fallbackWebPages(context, episode.pageUrl).firstOrNull()

            fallbackPage?.let {
                ResolvedMedia.Unavailable(
                    pageUrl = it,
                    reason = "正在从所选剧集页面提取公开媒体地址。"
                )
            } ?: official
        }
    }

    private fun isHttpUrl(value: String): Boolean = runCatching {
        URI(value).let { it.scheme in setOf("http", "https") && !it.host.isNullOrBlank() }
    }.getOrDefault(false)

    private fun resolveOfficial(site: NetworkSite, episode: NetworkEpisode): ResolvedMedia {
        if (episode.vipRequired || NetworkCatalog.isVipRequired(episode.title)) {
            return ResolvedMedia.Restricted("该剧集需要视频网站会员权限，无法作为公开媒体在内置播放器中播放。")
        }
        val resolution = runCatching { NetworkCatalog.resolveEpisodeMediaResult(site, episode) }
            .getOrDefault(EpisodeMediaResolution())
        return classifyResolution(site, episode, resolution)
    }

    internal fun classifyResolution(
        site: NetworkSite,
        episode: NetworkEpisode,
        resolution: EpisodeMediaResolution
    ): ResolvedMedia {
        if (resolution.accessRestriction.isNotBlank()) {
            return ResolvedMedia.Restricted(resolution.accessRestriction)
        }
        if (NetworkCatalog.isPublicDirectMedia(resolution.mediaUrl)) {
            return ResolvedMedia.Direct(
                url = resolution.mediaUrl,
                headers = mapOf("User-Agent" to USER_AGENT, "Referer" to episode.pageUrl)
            )
        }

        if (isSelectedProviderPage(site, episode.pageUrl)) {
            return ResolvedMedia.Unavailable(
                pageUrl = episode.pageUrl,
                reason = "正在通过所选站点页面探测该集的公开媒体地址。"
            )
        }
        return ResolvedMedia.Restricted("未能从所选剧集解析出公开媒体地址，无法在内置播放器中播放。")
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
