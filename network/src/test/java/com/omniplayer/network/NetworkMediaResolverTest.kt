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

    @Test fun scriptExtractionReturnsAPlayableVideoWithRequestContext() {
        val result = NetworkNormalVideoProcessor.finishScriptExtraction(
            ScriptExtractionResult.Video(1L, "https://cdn.example/episode.mp4", episode.pageUrl,
                "session=public", "Fixture agent", emptyList())
        )

        assertEquals(ResolvedMedia.Direct("https://cdn.example/episode.mp4", mapOf(
            "User-Agent" to "Fixture agent", "Referer" to episode.pageUrl, "Cookie" to "session=public"
        )), result)
    }

    @Test fun parserMediaUsesParserPageAsReferer() {
        assertEquals("https://parser.example/play/123",
            NetworkNormalVideoProcessor.mediaReferer(
                episode.pageUrl, "https://parser.example/play/123", fromFallbackPage = true))
    }

    @Test fun officialScriptMediaKeepsSelectedEpisodeAsReferer() {
        assertEquals(episode.pageUrl,
            NetworkNormalVideoProcessor.mediaReferer(
                episode.pageUrl, "https://parser.example/play/123", fromFallbackPage = false))
    }

    @Test fun rejectedParserMediaRetriesOnceWithOfficialEpisodeReferer() {
        assertTrue(NetworkNormalVideoProcessor.shouldRetryWithOfficialEpisodeReferer(
            responseCode = 403,
            currentReferer = "https://parser.example/play/123",
            officialEpisodeReferer = episode.pageUrl,
            alreadyRetried = false
        ))
        assertTrue(!NetworkNormalVideoProcessor.shouldRetryWithOfficialEpisodeReferer(
            responseCode = 403,
            currentReferer = "https://parser.example/play/123",
            officialEpisodeReferer = episode.pageUrl,
            alreadyRetried = true
        ))
        assertTrue(!NetworkNormalVideoProcessor.shouldRetryWithOfficialEpisodeReferer(
            responseCode = 403,
            currentReferer = episode.pageUrl,
            officialEpisodeReferer = episode.pageUrl,
            alreadyRetried = false
        ))
        assertTrue(!NetworkNormalVideoProcessor.shouldRetryWithOfficialEpisodeReferer(
            responseCode = 404,
            currentReferer = "https://parser.example/play/123",
            officialEpisodeReferer = episode.pageUrl,
            alreadyRetried = false
        ))
    }

    @Test fun parserHostAccessFailureAdvancesButProviderRestrictionStaysVisible() {
        val remainingRoutes = listOf("https://parser.example/?url=episode")
        assertTrue(NetworkNormalVideoProcessor.shouldRetryParserAfterHttpFailure(
            responseCode = 403,
            siteId = "tencent",
            mediaUrl = "https://jiexi.ag9y.vip/video.m3u8",
            remainingPages = remainingRoutes
        ))
        assertTrue(!NetworkNormalVideoProcessor.shouldRetryParserAfterHttpFailure(
            responseCode = 403,
            siteId = "tencent",
            mediaUrl = "https://v.qq.com/video.m3u8",
            remainingPages = remainingRoutes
        ))
        assertTrue(!NetworkNormalVideoProcessor.shouldRetryParserAfterHttpFailure(
            responseCode = 403,
            siteId = "tencent",
            mediaUrl = "https://jiexi.ag9y.vip/video.m3u8",
            remainingPages = emptyList()
        ))
        assertTrue(!NetworkNormalVideoProcessor.shouldRetryParserAfterHttpFailure(
            responseCode = 404,
            siteId = "tencent",
            mediaUrl = "https://jiexi.ag9y.vip/video.m3u8",
            remainingPages = remainingRoutes
        ))
    }

    @Test fun scriptExtractionWithoutPublicMediaReturnsAPlayerMessage() {
        val invalid = NetworkNormalVideoProcessor.finishScriptExtraction(
            ScriptExtractionResult.Video(1L, "blob:https://video.example/episode", episode.pageUrl,
                "", "Fixture agent", emptyList())
        )
        assertTrue(invalid is ResolvedMedia.Empty)
        assertEquals(ResolvedMedia.Empty("播放失败，请重试"), NetworkNormalVideoProcessor.finishScriptExtraction(
            ScriptExtractionResult.Empty(1L, "播放失败，请重试")))
    }

    @Test fun clearYoukuManifestMustBelongToTheSelectedEpisode() {
        val manifest = "https://pl-ali.youku.com/playlist/m3u8?vid=XNjEyMTczODY1Mg%3D%3D&ups_key=public"
        val selected = "https://v.youku.com/v_show/id_XNjEyMTczODY1Mg==.html"

        assertTrue(NetworkMediaCandidates.isPublicMedia(manifest))
        assertEquals(androidx.media3.common.MimeTypes.APPLICATION_M3U8, networkMediaMimeType(manifest))
        assertTrue(NetworkNormalVideoProcessor.isYoukuManifestForEpisode(manifest, selected))
        assertTrue(!NetworkNormalVideoProcessor.isYoukuManifestForEpisode(manifest,
            "https://v.youku.com/v_show/id_Xother.html"))
        assertTrue(!NetworkNormalVideoProcessor.isYoukuManifestForEpisode(
            manifest.replace("https://", "http://"), selected))
        assertTrue(NetworkNormalVideoProcessor.isClearHlsManifest("#EXTM3U\n#EXTINF:5\nsegment.ts"))
        assertTrue(!NetworkNormalVideoProcessor.isClearHlsManifest(
            "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\""))
        assertTrue(!NetworkNormalVideoProcessor.isClearHlsManifest(
            "#EXTM3U\n#EXT-X-SESSION-KEY:METHOD=SAMPLE-AES"))
    }
}
