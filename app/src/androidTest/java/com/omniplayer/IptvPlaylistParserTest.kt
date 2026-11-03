package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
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
}
