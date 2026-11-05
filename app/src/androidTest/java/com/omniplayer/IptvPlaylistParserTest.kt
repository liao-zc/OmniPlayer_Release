package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.live.IptvPlaylistRepository
import com.omniplayer.live.IptvChannel
import com.omniplayer.live.IptvStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IptvPlaylistParserTest {
    @Test fun keepsLiveChannelUrlAndMetadataFromExtinf() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="CCTV1.cn" tvg-logo="https://cdn.example/cctv1.png" group-title="央视",CCTV-1 综合
            https://cdn.example/live/cctv1/index.m3u8?token=abc
            #EXTINF:-1 group-title="卫视",测试卫视
            https://cdn.example/live/test-tv/index.m3u8
        """.trimIndent()

        val channels = IptvStore.parseM3u(playlist, "fixture")

        assertEquals(2, channels.size)
        assertEquals("CCTV-1 综合", channels[0].name)
        assertEquals("央视", channels[0].group)
        assertEquals("https://cdn.example/cctv1.png", channels[0].logo)
        assertEquals("https://cdn.example/live/cctv1/index.m3u8?token=abc", channels[0].url)
        assertEquals("卫视", channels[1].group)
        assertTrue(channels.all { it.url.startsWith("https://cdn.example/live/") })
    }

    @Test fun loadsPlaylistFromTheSelectedPhoneFilePath() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = java.io.File(context.cacheDir, "selected-playlist.m3u")
        file.writeText("#EXTM3U\n#EXTINF:-1,本地测试频道\nhttps://example.test/live.m3u8\n", Charsets.UTF_8)

        try {
            val body = IptvPlaylistRepository.fetch(file.absolutePath)
            val channels = IptvStore.parseM3u(body, file.name)
            assertEquals(1, channels.size)
            assertEquals("本地测试频道", channels.single().name)
        } finally {
            file.delete()
        }
    }

    @Test fun emptyOrInvalidCachedPlaylistRequiresAnInitialRefresh() {
        assertTrue(IptvStore.needsInitialPlaylistRefresh(emptyList()))
        assertTrue(IptvStore.needsInitialPlaylistRefresh(listOf(IptvChannel("坏频道", "not-a-url", "其他", "", "bad"))))
    }

    @Test fun validCachedPlaylistDoesNotRequireAnInitialRefresh() {
        val channel = IptvChannel("测试频道", "https://example.test/live.m3u8", "其他", "", "valid")
        assertTrue(IptvStore.isValidChannel(channel))
        assertEquals(false, IptvStore.needsInitialPlaylistRefresh(listOf(channel)))
    }
}
