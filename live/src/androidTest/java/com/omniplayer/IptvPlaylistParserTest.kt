package com.omniplayer

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.live.IptvActivity
import com.omniplayer.live.IptvStore
import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvSource
import com.omniplayer.live.model.IptvStreamAlternative
import com.omniplayer.core.FeatureDownloadDirectories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class IptvPlaylistParserTest {
    @Test fun legacySubscriptionSnapshotsMoveToTheLiveCacheFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sourceUrl = "https://example.test/legacy-${System.nanoTime()}.m3u"
        val key = "playlist-cache-" + MessageDigest.getInstance("SHA-256")
            .digest(sourceUrl.trim().toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        val body = "#EXTM3U\n#EXTINF:-1,Legacy\nhttps://stream.example/live.m3u8\n"
        val legacy = File(File(context.filesDir, "iptv-subscriptions"), "$key.m3u")
        val migrated = File(File(FeatureDownloadDirectories.cachePath(context, "live"), "iptv-subscriptions"), "$key.m3u")

        legacy.parentFile?.mkdirs()
        legacy.writeText(body, Charsets.UTF_8)
        try {
            assertEquals(body, IptvStore.cachedSubscriptionSnapshot(context, sourceUrl))
            assertTrue(migrated.isFile)
            assertTrue(!legacy.exists())
        } finally {
            legacy.delete()
            migrated.delete()
        }
    }

    @Test fun playlistCachePersistsAlternateStreamUrlsMimeTypesAndConnectionTimes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sourceUrl = "https://example.test/fallback-${System.currentTimeMillis()}.m3u"
        val alternatives = listOf(IptvStreamAlternative("https://example.test/backup.ts", "video/mp2t", 84L))
        val channel = IptvChannel(
            "Fallback channel", "https://example.test/primary", "Test", "", "fallback-channel",
            alternateStreams = alternatives,
            connectionTimeMs = 41L
        )

        IptvStore.savePlaylist(context, sourceUrl, listOf(channel))

        val cached = IptvStore.cachedPlaylist(context, sourceUrl).single()
        assertEquals(alternatives, cached.alternateStreams)
        assertEquals(41L, cached.connectionTimeMs)
    }

    @Test fun sevenPlaylistCachesPersistAsAppFilesAndReloadWithoutPreferenceBlobs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val channel = IptvChannel("稳定频道", "https://example.test/live.m3u8", "测试组", "", "stable")
        repeat(7) { index ->
            val url = "https://example.test/source-$index.m3u"
            IptvStore.savePlaylist(context, url, List(250) { channel.copy(id = "$index-$it", name = "频道 $it") })
            assertEquals(250, IptvStore.cachedPlaylist(context, url).size)
        }
        val cacheFolder = java.io.File(FeatureDownloadDirectories.cachePath(context, "live"), "iptv-playlists")
        assertTrue("all seven source caches should be file-backed",
            cacheFolder.listFiles()?.count { it.extension == "json" }?.let { it >= 7 } == true)
    }

    @Test fun legacyPlaylistPreferenceXmlIsStreamedToFilesAndRemovedFromPreferenceXml() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsXml = java.io.File(context.cacheDir, "legacy-iptv-prefs.xml")
        val playlistJson = "[{&quot;name&quot;:&quot;迁移频道&quot;,&quot;url&quot;:&quot;https://example.test/live.m3u8&quot;}]"
        prefsXml.writeText(
            "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"sources\">[]</string><string name=\"playlist-cache-fixture\">$playlistJson</string></map>",
            Charsets.UTF_8
        )
        try {
            assertTrue(IptvStore.migrateLegacyPlaylistCacheXml(context, prefsXml))
            val cleanedXml = prefsXml.readText(Charsets.UTF_8)
            assertTrue(cleanedXml.contains("sources"))
            assertTrue(!cleanedXml.contains("playlist-cache-fixture"))
            assertEquals(
                "[{\"name\":\"迁移频道\",\"url\":\"https://example.test/live.m3u8\"}]",
                java.io.File(FeatureDownloadDirectories.cachePath(context, "live"), "iptv-playlists/playlist-cache-fixture.json").readText(Charsets.UTF_8)
            )
        } finally {
            prefsXml.delete()
            java.io.File(FeatureDownloadDirectories.cachePath(context, "live"), "iptv-playlists/playlist-cache-fixture.json").delete()
        }
    }

    @Test fun openingLiveWithSevenCachedSourcesKeepsTheActivityAlive() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val oldSources = IptvStore.sources(context)
        val oldSelected = IptvStore.selectedSource(context)
        val sources = (0 until 7).map { index ->
            IptvSource("Fixture $index", "https://fixture.example/$index.m3u")
        }
        IptvStore.saveSources(context, sources)
        IptvStore.selectSource(context, sources.first().name)
        sources.forEachIndexed { index, source ->
            IptvStore.savePlaylist(context, source.url, List(250) { item ->
                IptvChannel("频道 $item", "https://fixture.example/$index/$item.m3u8", "测试分组", "", "$index-$item")
            })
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
}
