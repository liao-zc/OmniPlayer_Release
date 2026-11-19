package com.omniplayer.network

import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Opt-in live provider contract check. It runs in the network module's JVM and never starts the app
 * or an emulator. Use -PnetworkOnlineAcceptance=true to enable external HTTP requests.
 */
class NetworkOnlineAcceptanceTest {
    @Test
    fun fiveProvidersAndThreeQueriesReturnOwnedSeriesAndEpisodes() {
        assumeTrue(
            "Live provider checks are opt-in; pass -PnetworkOnlineAcceptance=true",
            System.getProperty("omni.network.onlineAcceptance") == "true"
        )

        val expectedProviderIds = setOf("youku", "iqiyi", "tencent", "mango", "bilibili")
        val sites = NetworkSites.defaults.filter { it.id in expectedProviderIds }
        assertTrue("All five built-in providers must be available", sites.map { it.id }.toSet() == expectedProviderIds)

        val queries = listOf("\u5c11\u5e74\u5305\u9752\u5929", "\u6211\u662f\u6b4c\u624b", "\u4e2d\u56fd\u597d\u58f0\u97f3")
        val failures = mutableListOf<String>()

        sites.forEach siteLoop@{ site ->
            queries.forEach queryLoop@{ query ->
                val results = NetworkCatalog.fetch(site, site.searchUrl(query))
                val providerResults = results.filter { it.siteId == site.id }
                if (providerResults.isEmpty()) {
                    failures += "${site.id}/${query}: no result owned by selected provider"
                    return@queryLoop
                }

                val normalizedQuery = query.filterNot(Char::isWhitespace)
                val matching = providerResults.filter {
                    it.title.filterNot(Char::isWhitespace).contains(normalizedQuery)
                }
                if (matching.isEmpty()) {
                    failures += "${site.id}/${query}: provider results do not retain query identity"
                    return@queryLoop
                }

                val candidates = matching.sortedWith(
                    compareByDescending<com.omniplayer.network.model.NetworkVideo> { it.episodes.size }
                        .thenByDescending { it.episodeCount }
                )
                val detail = candidates.asSequence()
                    .take(2)
                    .mapNotNull { video ->
                        runCatching { NetworkCatalog.fetchDetail(site, video) }.getOrNull()
                            ?.takeIf { it.video.siteId == site.id && it.video.url == video.url }
                    }
                    .firstOrNull { detail ->
                        detail.episodes.any { episode ->
                            episode.title.isNotBlank() &&
                                episode.pageUrl.startsWith("https://") &&
                                NetworkCatalog.isOfficialSitePage(site, episode.pageUrl)
                        }
                    }

                if (detail == null) {
                    failures += "${site.id}/${query}: no matching official episode list"
                    return@queryLoop
                }

                val publicEpisodes = detail.episodes.filterNot { it.vipRequired }
                if (publicEpisodes.isEmpty() && detail.episodes.isNotEmpty() && detail.episodes.all { it.vipRequired }) {
                    // Provider restriction is a valid, visible outcome. Never bypass VIP, login, or DRM.
                    return@queryLoop
                }
                val episode = publicEpisodes.firstOrNull()
                if (episode == null) {
                    failures += "${site.id}/${query}: no public episode; restriction was not identified"
                    return@queryLoop
                }

                val resolution = NetworkCatalog.resolveEpisodeMediaResult(site, episode)
                val validDirectMedia = resolution.mediaUrl.isNotBlank() &&
                    NetworkCatalog.isPublicDirectMedia(resolution.mediaUrl)
                val parserHandoff = resolution.mediaUrl.isBlank() &&
                    resolution.accessRestriction.isBlank() &&
                    NetworkMediaResolver.isSelectedProviderPage(site, episode.pageUrl)
                if (!validDirectMedia && !parserHandoff && resolution.accessRestriction.isBlank()) {
                    failures += "${site.id}/${query}: episode produced neither public media nor an official parser handoff"
                }
            }
        }

        assertTrue("Online provider acceptance failed: ${failures.joinToString(" | ")}", failures.isEmpty())
    }
}

