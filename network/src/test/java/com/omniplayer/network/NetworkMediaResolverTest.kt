package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkMediaResolverTest {
    private val site = NetworkSite(
        id = "fixture",
        name = "Fixture",
        homepage = "https://video.example/",
        searchTemplate = "https://video.example/search?q={query}"
    )
    private val episode = NetworkEpisode("ep-1", "Episode 1", "https://video.example/watch/ep-1")

    @Test fun publicDirectStreamUsesTheNativePlayerRoute() {
        val result = NetworkMediaResolver.classifyResolution(
            site,
            episode,
            EpisodeMediaResolution(mediaUrl = "https://cdn.example/ep-1.m3u8?token=public")
        )

        assertTrue(result is ResolvedMedia.Direct)
        assertEquals("https://cdn.example/ep-1.m3u8?token=public", (result as ResolvedMedia.Direct).url)
    }

    @Test fun unresolvedEpisodeNeverFallsBackToTheOfficialPage() {
        val result = NetworkMediaResolver.classifyResolution(site, episode, EpisodeMediaResolution())

        assertTrue(result is ResolvedMedia.Restricted)
        assertTrue((result as ResolvedMedia.Restricted).reason.contains("未公开提供"))
    }

    @Test fun providerAccessRestrictionRemainsVisible() {
        val reason = "该视频需要会员权限"
        val result = NetworkMediaResolver.classifyResolution(
            site,
            episode,
            EpisodeMediaResolution(accessRestriction = reason)
        )

        assertEquals(ResolvedMedia.Restricted(reason), result)
    }
}
