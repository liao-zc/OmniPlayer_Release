package com.omniplayer.network

import com.omniplayer.network.model.NetworkSite
import com.omniplayer.network.model.NetworkVideo

/** Keeps app search cards aligned with the result cards users see on the provider's page. */
internal object NetworkOfficialSearchPolicy {
    fun selectResults(
        site: NetworkSite,
        providerResults: List<NetworkVideo>,
        officialPageResults: List<NetworkVideo>
    ): List<NetworkVideo> {
        if (officialPageResults.isEmpty()) {
            return providerResults
                .filter { result ->
                    val playbackSite = NetworkSites.defaults.firstOrNull { it.id == result.siteId }
                    playbackSite?.id == site.id &&
                        NetworkCatalog.isOfficialSearchVideoPage(site, result.url)
                }
                .distinctBy { NetworkCatalog.stableSearchIdentity(it.url) }
        }

        val providerByPage = providerResults
            .filter { it.siteId == site.id }
            .associateBy { NetworkCatalog.stableSearchIdentity(it.url) }

        return officialPageResults
            .filter { result ->
                val playbackSite = NetworkSites.defaults.firstOrNull { it.id == result.siteId } ?: return@filter false
                playbackSite.id == site.id &&
                    result.searchSiteId == site.id &&
                    result.siteId in NetworkSiteSearchAdapters.providerSiteIds() &&
                    NetworkCatalog.isOfficialSearchVideoPage(playbackSite, result.url)
            }
            .distinctBy { NetworkCatalog.stableSearchIdentity(it.url) }
            .map { official ->
                val provider = providerByPage[NetworkCatalog.stableSearchIdentity(official.url)] ?: return@map official
                official.copy(
                    poster = official.poster.ifBlank { provider.poster },
                    description = official.description.ifBlank { provider.description },
                    episodeCount = official.episodeCount.takeIf { it > 0 } ?: provider.episodeCount,
                    durationSeconds = official.durationSeconds.takeIf { it > 0L } ?: provider.durationSeconds,
                    episodes = official.episodes.ifEmpty { provider.episodes },
                    episodeCollectionId = official.episodeCollectionId.ifBlank { provider.episodeCollectionId },
                    vipRequired = official.vipRequired || provider.vipRequired,
                    isSupplementary = official.isSupplementary || provider.isSupplementary,
                    isOfficialCollection = official.isOfficialCollection || provider.isOfficialCollection,
                    searchSiteId = site.id
                )
            }
    }

    fun parseDurationSeconds(value: String): Long {
        val text = value.trim().replace('\uFF1A', ':')
            .replace(Regex("(?i)^(?:duration|\\u65f6\\u957f)\\s*:?\\s*"), "")
        val clock = Regex("^(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})$")
            .matchEntire(text) ?: return Regex("(?i)^(\\d{1,4})\\s*(?:\\u5206\\u949f|min)$")
                .matchEntire(text)?.groupValues?.getOrNull(1)?.toLongOrNull()?.times(60L) ?: 0L
        val hours = clock.groupValues[1].toLongOrNull() ?: 0L
        val minutes = clock.groupValues[2].toLongOrNull() ?: 0L
        val seconds = clock.groupValues[3].toLongOrNull() ?: return 0L
        return if (clock.groupValues[1].isNotBlank()) {
            hours * 3600L + minutes * 60L + seconds
        } else {
            minutes * 60L + seconds
        }
    }

    fun parseEpisodeCount(value: String): Int {
        val count = Regex("(?:\\u5171|\\u5168|\\u66f4\\u65b0\\u81f3|\\u66f4\\u65b0\\u5230|\\u5df2\\u66f4\\u65b0|\\u8fde\\u8f7d\\u81f3)?\\s*(\\d{1,3})\\s*(?:\\u96c6|\\u671f|\\u8bdd|\\u56de)")
            .find(value)?.groupValues?.getOrNull(1)
            ?: Regex("(\\d{1,3})\\s*(?:\\u96c6|\\u671f|\\u8bdd|\\u56de)\\s*(?:\\u5168|\\u5927\\u7ed3\\u5c40|\\u5b8c\\u7ed3)?")
                .find(value)?.groupValues?.getOrNull(1)
        return count?.toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    fun isMetadataOnlyTitle(value: String): Boolean {
        val title = value.trim()
        if (title.isBlank() || title.matches(Regex("\\d{1,3}"))) return true
        return title.matches(
            Regex("\\d+(?:\\.\\d+)?\\s*(?:\\u4e07|\\u4ebf|\\u96c6|\\u671f|\\u8bdd)?(?:\\s+\\d+)?(?:\\s+\\d+(?::\\d{2}){1,2})?")
        )
    }
}
