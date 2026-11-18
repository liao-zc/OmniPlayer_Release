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

    @Test fun vipEpisodeReturnsEmptyBeforeConsideringAPlayableCandidate() {
        val vipEpisode = episode.copy(vipRequired = true)
        val result = NetworkMediaResolver.classifyResolution(
            site,
            vipEpisode,
            EpisodeMediaResolution(mediaUrl = "https://cdn.example/ep-1.mp4")
        )

        assertTrue(result is ResolvedMedia.Empty)
        assertTrue((result as ResolvedMedia.Empty).reason.contains("会员"))
    }

    @Test fun unresolvedOfficialEpisodeUsesTheBoundedPageProbeFallback() {
        val result = NetworkMediaResolver.classifyResolution(site, episode, EpisodeMediaResolution())

        assertTrue(result is ResolvedMedia.NeedsScript)
        assertEquals(episode.pageUrl, (result as ResolvedMedia.NeedsScript).pageUrl)
    }

    @Test fun unresolvedEpisodeFromAnotherProviderRemainsRestricted() {
        val unrelated = episode.copy(pageUrl = "https://other.example/watch/ep-1")

        val result = NetworkMediaResolver.classifyResolution(site, unrelated, EpisodeMediaResolution())

        assertTrue(result is ResolvedMedia.Empty)
    }

    @Test fun providerAccessRestrictionRemainsVisible() {
        val reason = "该视频需要会员权限"
        val result = NetworkMediaResolver.classifyResolution(
            site,
            episode,
            EpisodeMediaResolution(accessRestriction = reason)
        )

        assertEquals(ResolvedMedia.Empty(reason), result)
    }
}
