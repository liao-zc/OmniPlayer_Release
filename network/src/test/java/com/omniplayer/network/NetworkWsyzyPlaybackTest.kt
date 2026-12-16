package com.omniplayer.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkWsyzyPlaybackTest {
    @Test
    fun explicitlySelectedParserRunsBeforeDirectMediaShortcut() {
        val episodeUrl = "https://media.example/episode.m3u8?token=abc"
        val parser = NetworkParseSources.choicesForSite(NetworkParseSources.defaults, "wsyzy").first()

        val result = NetworkNormalVideoProcessor.resolveWsyzyMedia(episodeUrl, parser)

        assertTrue(result is ResolvedMedia.NeedsScript)
        assertEquals(parser.pageUrl(episodeUrl), (result as ResolvedMedia.NeedsScript).pageUrl)
    }

    @Test
    fun automaticModeKeepsDirectMediaShortcut() {
        val episodeUrl = "https://media.example/episode.m3u8?token=abc"

        val result = NetworkNormalVideoProcessor.resolveWsyzyMedia(episodeUrl, null)

        assertTrue(result is ResolvedMedia.Direct)
        assertEquals(episodeUrl, (result as ResolvedMedia.Direct).url)
    }

    @Test
    fun automaticModeUsesSitePlayerForEpisodePages() {
        val episodeUrl = "https://go.88lin.eu.org/vip/?vodId=123"

        val result = NetworkNormalVideoProcessor.resolveWsyzyMedia(episodeUrl, null)

        assertTrue(result is ResolvedMedia.NeedsScript)
        assertEquals(NetworkCloudLibrary.playerPage(episodeUrl), (result as ResolvedMedia.NeedsScript).pageUrl)
    }
}
