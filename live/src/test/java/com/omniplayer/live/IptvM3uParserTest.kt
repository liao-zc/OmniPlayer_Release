package com.omniplayer.live

import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.source.IptvM3uParser
import com.omniplayer.live.source.IptvPlaylistPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IptvM3uParserTest {
    @Test fun parsesExtinfMetadataAndKeepsHttpStreams() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="CCTV1.cn" tvg-logo="https://cdn.example/cctv1.png" group-title="央视",CCTV-1 综合
            https://cdn.example/live/cctv1/index.m3u8?token=abc
            #EXTINF:-1 group-title="卫视",测试卫视
            http://cdn.example/live/test-tv/index.m3u8
        """.trimIndent()

        val channels = IptvM3uParser.parse(playlist)

        assertEquals(2, channels.size)
        assertEquals("CCTV-1 综合", channels[0].name)
        assertEquals("央视", channels[0].group)
        assertEquals("https://cdn.example/cctv1.png", channels[0].logo)
        assertEquals("https://cdn.example/live/cctv1/index.m3u8?token=abc", channels[0].url)
        assertEquals("卫视", channels[1].group)
        assertEquals("http://cdn.example/live/test-tv/index.m3u8", channels[1].url)
    }

    @Test fun parsesLogoAttributesWithFlexibleSpacingQuotesAndProtocolRelativeUrls() {
        val playlist = """
            #EXTINF:-1 tvg-logo = '//logos.example/cctv.png' ,CCTV-1
            https://stream.example/one
            #EXTINF:-1 tvg-logo='https://logos.example/cctv2.png',CCTV-2
            https://stream.example/two
            #EXTINF:-1 tvg-logo=https://logos.example/cctv3.png,CCTV-3
            https://stream.example/three
        """.trimIndent()

        val channels = IptvM3uParser.parse(playlist)

        assertEquals(
            listOf(
                "https://logos.example/cctv.png",
                "https://logos.example/cctv2.png",
                "https://logos.example/cctv3.png"
            ),
            channels.map { it.logo }
        )
    }

    @Test fun resetsMetadataBetweenEntriesAndDeduplicatesStableChannelIds() {
        val playlist = """
            #EXTINF:-1 tvg-id="one" group-title="News",Channel One
            https://cdn.example/one.m3u8
            #EXTINF:-1 tvg-id="one" tvg-logo="https://logos.example/one.png",Channel One
            https://cdn.example/one.m3u8
            #EXTINF:-1,Channel Two
            https://cdn.example/two.m3u8
        """.trimIndent()

        val channels = IptvM3uParser.parse(playlist)

        assertEquals(2, channels.size)
        assertEquals("News", channels.first().group)
        assertEquals("https://logos.example/one.png", channels.first().logo)
        assertEquals("其他", channels.last().group)
        assertEquals("https://cdn.example/two.m3u8", channels.last().url)
    }

    @Test fun parsesRepositoryDisabledExtinfAndUrlCandidates() {
        val playlist = """
            #EXTINF:-1 tvg-id="CCTV-1",CCTV-1
            https://cdn.example/cctv1-active.m3u8
            # APTV-DISABLED channel="CCTV-1" reason="not selected"
            #DISABLED-EXTINF:-1 tvg-id="CCTV-1",CCTV-1
            #DISABLED-URL:http://cdn.example/cctv1-disabled.m3u8
            # APTV-DISABLED channel="CCTV-5" reason="not probed"
            #DISABLED-EXTINF:-1 tvg-id="CCTV-5",CCTV-5
            #DISABLED-URL:http://cdn.example/cctv5-disabled.m3u8
        """.trimIndent()

        val channels = IptvM3uParser.parse(playlist)

        assertEquals(3, channels.size)
        assertEquals("https://cdn.example/cctv1-active.m3u8", channels[0].url)
        assertEquals("http://cdn.example/cctv1-disabled.m3u8", channels[1].url)
        assertEquals("CCTV-5", channels[2].name)
        assertEquals("http://cdn.example/cctv5-disabled.m3u8", channels[2].url)
    }

    @Test fun sourceTrustModeKeepsEnabledEntriesAndIgnoresCommentedAlternatives() {
        val playlist = """
            #EXTINF:-1 tvg-id="CCTV-1",CCTV-1
            https://cdn.example/cctv1-active.m3u8
            # APTV-DISABLED channel="CCTV-1" reason="not selected"
            #DISABLED-EXTINF:-1 tvg-id="CCTV-1",CCTV-1
            #DISABLED-URL:https://cdn.example/cctv1-disabled.m3u8
            # https://cdn.example/cctv1-commented.m3u8
            #EXTINF:-1 tvg-id="CCTV-5",CCTV-5
            https://cdn.example/cctv5-active.m3u8
        """.trimIndent()

        val channels = IptvM3uParser.parse(playlist, includeDisabledAlternatives = false)

        assertEquals(
            listOf("https://cdn.example/cctv1-active.m3u8", "https://cdn.example/cctv5-active.m3u8"),
            channels.map { it.url }
        )
    }

    @Test fun cachedPlaylistRequiresRefreshOnlyWhenNoValidHttpChannelExists() {
        val valid = IptvChannel("频道", "https://example.test/live.m3u8", "其他", "", "valid")
        val invalid = IptvChannel("坏频道", "file:///private/live.m3u8", "其他", "", "bad")
        assertTrue(IptvPlaylistPolicy.needsInitialRefresh(emptyList()))
        assertTrue(IptvPlaylistPolicy.needsInitialRefresh(listOf(invalid)))
        assertTrue(IptvPlaylistPolicy.isValidChannel(valid))
        assertEquals(false, IptvPlaylistPolicy.needsInitialRefresh(listOf(valid)))
    }

    @Test fun localPlaylistRepositoryReadsSelectedUtf8File() {
        val file = java.io.File.createTempFile("selected-playlist", ".m3u")
        try {
            file.writeText("#EXTM3U\n#EXTINF:-1,本地频道\nhttps://example.test/live.m3u8\n", Charsets.UTF_8)
            assertEquals(file.readText(Charsets.UTF_8), IptvPlaylistRepository.fetch(file.absolutePath))
            assertEquals(file.readText(Charsets.UTF_8), IptvPlaylistRepository.fetch(file.toURI().toString()))
        } finally {
            file.delete()
        }
    }

    @Test fun rejectsOversizedPlaylistBeforeAllocatingUnboundedChannelList() {
        val playlist = buildString {
            repeat(50_001) { index ->
                append("#EXTINF:-1,CH$index\nhttps://example.test/$index.m3u8\n")
            }
        }

        val error = runCatching { IptvM3uParser.parse(playlist) }.exceptionOrNull()

        assertTrue(error?.message?.contains("50000") == true)
    }
}
