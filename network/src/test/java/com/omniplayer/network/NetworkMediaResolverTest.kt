package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkMediaResolverTest {

    @Test fun pendingPlaybackDeadlineCoversEverySequentialParserRoute() {
        assertEquals(52_000L, networkResolutionDeadlineMs(true, false, 6))
        assertEquals(66_000L, networkResolutionDeadlineMs(true, true, 8))
        assertEquals(150_000L, networkResolutionDeadlineMs(false, false, 8))
    }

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

    @Test fun providerSpecificMediaHeadersReachTheNativePlayer() {
        val result = NetworkMediaResolver.classifyResolution(
            site,
            episode,
            EpisodeMediaResolution(
                mediaUrl = "https://cdn.example/ep-1.mp4",
                headers = mapOf("Host" to "video.dispatch.tc.qq.com")
            )
        ) as ResolvedMedia.Direct

        assertEquals("video.dispatch.tc.qq.com", result.headers["Host"])
    }

    @Test fun redirectedEpisodeUsesTheDestinationProviderForNativePlayback() {
        val youku = NetworkSites.defaults.first { it.id == "youku" }
        val episode = NetworkEpisode("ep-1", "第1集", "https://v.youku.com/v_show/id_example.html")
        val finalPage = "https://v.qq.com/x/cover/series/episode.html"
        val result = NetworkMediaResolver.classifyResolution(
            youku,
            episode,
            EpisodeMediaResolution(
                mediaUrl = "https://video.dispatch.tc.qq.com/episode.m3u8",
                resolvedPageUrl = finalPage,
                providerSiteId = "tencent"
            )
        ) as ResolvedMedia.Direct

        assertEquals("tencent", result.providerSiteId)
        assertEquals(finalPage, result.providerEpisodeUrl)
        assertEquals(finalPage, result.headers["Referer"])
    }

    @Test fun redirectedOfficialPageFallsBackThroughTheDestinationSiteScript() {
        val youku = NetworkSites.defaults.first { it.id == "youku" }
        val episode = NetworkEpisode("ep-1", "第1集", "https://v.youku.com/v_show/id_example.html")
        val finalPage = "https://v.qq.com/x/cover/series/episode.html"
        val result = NetworkMediaResolver.classifyResolution(
            youku,
            episode,
            EpisodeMediaResolution(resolvedPageUrl = finalPage, providerSiteId = "tencent")
        ) as ResolvedMedia.NeedsScript

        assertEquals("tencent", result.providerSiteId)
        assertEquals(finalPage, result.pageUrl)
    }

    @Test fun bilibiliDashKeepsVideoAndAudioResourcesTogetherForTheNativePlayer() {
        val bilibili = NetworkSites.defaults.first { it.id == "bilibili" }
        val episode = NetworkEpisode("BV1fixture", "Episode 1", "https://www.bilibili.com/video/BV1fixture")
        val video = "https://upos-sz-mirrorcos.bilivideo.com/video.m4s?token=v"
        val audio = "https://upos-sz-mirrorcos.bilivideo.com/audio.m4s?token=a"

        val result = NetworkMediaResolver.classifyResolution(
            bilibili, episode, EpisodeMediaResolution(mediaUrl = video, audioUrl = audio)
        )

        assertTrue(result is ResolvedMedia.Direct)
        assertEquals(video, (result as ResolvedMedia.Direct).url)
        assertEquals(audio, result.secondaryAudioUrl)
    }

    @Test fun vipEpisodeUsesTheSameNativeMediaRouteAsOtherEpisodes() {
        val vipEpisode = episode.copy(vipRequired = true)
        val result = NetworkMediaResolver.classifyResolution(
            site,
            vipEpisode,
            EpisodeMediaResolution(mediaUrl = "https://cdn.example/ep-1.mp4")
        )

        assertTrue(result is ResolvedMedia.Direct)
        assertEquals("https://cdn.example/ep-1.mp4", (result as ResolvedMedia.Direct).url)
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

    @Test fun accessRestrictionStaysInTheSharedExtractionFlow() {
        val reason = "该视频需要会员权限"
        val result = NetworkMediaResolver.classifyResolution(
            site,
            episode,
            EpisodeMediaResolution(accessRestriction = reason)
        )

        assertTrue(result is ResolvedMedia.NeedsScript)
        val providerRoute = result as ResolvedMedia.NeedsScript
        assertEquals(reason, providerRoute.reason)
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

    @Test fun scriptExtractionPreservesSiteDrmLicenseConfiguration() {
        val drm = NetworkDrmConfiguration(
            schemeUuid = "edef8ba9-79d6-4ace-a3c8-27dcd51d21ed",
            licenseUri = "https://license.example/widevine",
            requestHeaders = mapOf("Authorization" to "Bearer session")
        )
        val result = NetworkNormalVideoProcessor.finishScriptExtraction(
            ScriptExtractionResult.Video(
                sessionId = 1L,
                url = "https://cdn.example/episode.mpd",
                referer = episode.pageUrl,
                cookie = "",
                userAgent = "Fixture agent",
                remainingPages = emptyList(),
                mimeType = androidx.media3.common.MimeTypes.APPLICATION_MPD,
                drmConfiguration = drm
            )
        )

        assertTrue(result is ResolvedMedia.Direct)
        assertEquals(androidx.media3.common.MimeTypes.APPLICATION_MPD, (result as ResolvedMedia.Direct).mimeType)
        assertEquals(drm, result.drmConfiguration)
    }

    @Test fun parserMediaUsesParserPageAsReferer() {
        assertEquals("https://parser.example/play/123",
            NetworkNormalVideoProcessor.mediaReferer(
                episode.pageUrl, "https://parser.example/play/123", fromFallbackPage = true))
    }

    @Test fun mangoParserMediaUsesOfficialEpisodeRefererOnFirstRequest() {
        val episodeUrl = "https://www.mgtv.com/b/329630/5630668.html"
        assertEquals(episodeUrl, NetworkNormalVideoProcessor.mediaReferer(
            episodeUrl, "https://parser.example/play/123", fromFallbackPage = true, providerSiteId = "mango"))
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
        assertTrue(NetworkNormalVideoProcessor.shouldRetryWithOfficialEpisodeReferer(
            responseCode = 405,
            currentReferer = "https://parser.example/play/123",
            officialEpisodeReferer = episode.pageUrl,
            alreadyRetried = false
        ))
    }

    @Test fun accessFailureAdvancesForProviderAndParserMedia() {
        val remainingRoutes = listOf("https://parser.example/?url=episode")
        assertTrue(NetworkNormalVideoProcessor.shouldRetryParserAfterHttpFailure(
            responseCode = 403,
            remainingPages = remainingRoutes
        ))
        assertTrue(NetworkNormalVideoProcessor.shouldRetryParserAfterHttpFailure(
            responseCode = 403,
            remainingPages = remainingRoutes
        ))
        assertTrue(!NetworkNormalVideoProcessor.shouldRetryParserAfterHttpFailure(
            responseCode = 403,
            remainingPages = emptyList()
        ))
        assertTrue(!NetworkNormalVideoProcessor.shouldRetryParserAfterHttpFailure(
            responseCode = 404,
            remainingPages = remainingRoutes
        ))
    }

    @Test fun parserMainFrameHttpErrorsSkipTheDeadRouteImmediately() {
        assertTrue(NetworkNormalVideoProcessor.shouldAdvancePastParserHttpFailure(400))
        assertTrue(NetworkNormalVideoProcessor.shouldAdvancePastParserHttpFailure(404))
        assertTrue(NetworkNormalVideoProcessor.shouldAdvancePastParserHttpFailure(503))
        assertTrue(!NetworkNormalVideoProcessor.shouldAdvancePastParserHttpFailure(200))
        assertTrue(!NetworkNormalVideoProcessor.shouldAdvancePastParserHttpFailure(302))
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
