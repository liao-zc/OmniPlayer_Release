package com.omniplayer

import com.omniplayer.live.model.*

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.live.IptvPlaylistRepository
import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvSource
import com.omniplayer.live.IptvStore
import com.omniplayer.live.IptvActivity
import androidx.test.core.app.ActivityScenario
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

    @Test fun sevenPlaylistCachesPersistAsAppFilesAndReloadWithoutPreferenceBlobs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val channel = IptvChannel("稳定频道", "https://example.test/live.m3u8", "测试组", "", "stable")
        repeat(7) { index ->
            val url = "https://example.test/source-$index.m3u"
            IptvStore.savePlaylist(context, url, List(250) { channel.copy(id = "$index-$it", name = "频道 $it") })
            assertEquals(250, IptvStore.cachedPlaylist(context, url).size)
        }
        val cacheFolder = java.io.File(context.filesDir, "iptv-playlists")
        assertTrue("all seven source caches should be file-backed", cacheFolder.listFiles()?.count { it.extension == "json" }?.let { it >= 7 } == true)
    }

    @Test fun legacyPlaylistPreferenceXmlIsStreamedToFilesAndRemovedFromPreferenceXml() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsXml = java.io.File(context.cacheDir, "legacy-iptv-prefs.xml")
        val playlistJson = "[{&quot;name&quot;:&quot;迁移频道&quot;,&quot;url&quot;:&quot;https://example.test/live.m3u8&quot;}]"
        prefsXml.writeText("<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"sources\">[]</string><string name=\"playlist-cache-fixture\">$playlistJson</string></map>", Charsets.UTF_8)
        try {
            assertTrue(IptvStore.migrateLegacyPlaylistCacheXml(context, prefsXml))
            val cleanedXml = prefsXml.readText(Charsets.UTF_8)
            assertTrue(cleanedXml.contains("sources"))
            assertTrue(!cleanedXml.contains("playlist-cache-fixture"))
            assertEquals("[{\"name\":\"迁移频道\",\"url\":\"https://example.test/live.m3u8\"}]", java.io.File(context.filesDir, "iptv-playlists/playlist-cache-fixture.json").readText(Charsets.UTF_8))
        } finally {
            prefsXml.delete()
            java.io.File(context.filesDir, "iptv-playlists/playlist-cache-fixture.json").delete()
        }
    }

    @Test fun openingLiveWithSevenCachedSourcesKeepsTheActivityAlive() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val oldSources = IptvStore.sources(context)
        val oldSelected = IptvStore.selectedSource(context)
        val sources = (0 until 7).map { index -> com.omniplayer.live.model.IptvSource("Fixture $index", "https://fixture.example/$index.m3u") }
        IptvStore.saveSources(context, sources)
        IptvStore.selectSource(context, sources.first().name)
        sources.forEachIndexed { index, source ->
            IptvStore.savePlaylist(context, source.url, List(250) { item -> IptvChannel("频道 $item", "https://fixture.example/$index/$item.m3u8", "测试分组", "", "$index-$item") })
        }
        val scenario = ActivityScenario.launch(IptvActivity::class.java)
        try {
            Thread.sleep(2_000)
            scenario.onActivity { assertTrue("TV activity exited while showing seven sources", !it.isFinishing && !it.isDestroyed) }
        } finally {
            scenario.close()
            IptvStore.saveSources(context, oldSources)
            oldSelected?.let { IptvStore.selectSource(context, it) }
        }
    }

    @Test fun tooManyChannelsFailWithAnActionableMessageInsteadOfExhaustingMemory() {
        val playlist = buildString {
            append("#EXTM3U\n")
            repeat(50_001) { index -> append("#EXTINF:-1,CH$index\nhttps://example.test/$index.m3u8\n") }
        }
        val error = runCatching { IptvStore.parseM3u(playlist, "oversized") }.exceptionOrNull()
        assertTrue(error?.message?.contains("50000") == true)
    }
}
