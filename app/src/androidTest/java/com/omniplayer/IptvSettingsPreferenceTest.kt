package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.live.IptvStore
import com.omniplayer.live.model.IptvSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class IptvSettingsPreferenceTest {
    @Test
    fun perSourceOptimizationMigratesLegacyChoiceAndPersistsAcrossSourceEdits() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("iptv-player", 0)
        val hadSources = preferences.contains("sources")
        val oldSources = preferences.getString("sources", null)
        val hadDefaultMigration = preferences.contains("default-sources-v2-migrated")
        val oldDefaultMigration = preferences.getBoolean("default-sources-v2-migrated", false)
        val legacyKey = "optimize-channel-list-on-refresh"
        val hadLegacyChoice = preferences.contains(legacyKey)
        val oldLegacyChoice = preferences.getBoolean(legacyKey, true)

        try {
            preferences.edit()
                .putString("sources", JSONArray().put(JSONObject()
                    .put("name", "Existing")
                    .put("url", "https://existing.example/list.m3u")
                ).toString())
                .putBoolean("default-sources-v2-migrated", true)
                .putBoolean(legacyKey, false)
                .commit()

            val existing = IptvStore.sources(context).single()
            assertFalse(existing.optimizeChannelList)
            val migrated = JSONArray(preferences.getString("sources", "[]"))
            assertFalse(migrated.getJSONObject(0).getBoolean("optimizeChannelList"))

            val added = IptvSource("Added", "https://added.example/list.m3u")
            assertTrue(added.optimizeChannelList)
            IptvStore.saveSources(context, listOf(existing, added.copy(optimizeChannelList = false)))

            assertEquals(listOf(false, false), IptvStore.sources(context).map { it.optimizeChannelList })
            IptvStore.saveSources(context, listOf(existing, added))
            assertEquals(listOf(false, true), IptvStore.sources(context).map { it.optimizeChannelList })
        } finally {
            preferences.edit().apply {
                if (hadSources) putString("sources", oldSources) else remove("sources")
                if (hadDefaultMigration) putBoolean("default-sources-v2-migrated", oldDefaultMigration)
                else remove("default-sources-v2-migrated")
                if (hadLegacyChoice) putBoolean(legacyKey, oldLegacyChoice) else remove(legacyKey)
            }.commit()
        }
    }

    @Test
    fun refreshStoresTheDownloadedSubscriptionBeforeParsing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val url = "https://snapshot-test.example/${System.nanoTime()}.m3u"
        val body = "#EXTM3U\n#EXTINF:-1,Snapshot\nhttps://stream.example/live.m3u8\n"
        val key = "playlist-cache-" + MessageDigest.getInstance("SHA-256")
            .digest(url.trim().toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        val file = File(File(FeatureDownloadDirectories.cachePath(context, "live"), "iptv-subscriptions"), "$key.m3u")

        try {
            IptvStore.cacheSubscriptionSnapshot(context, url, body)

            assertTrue(file.isFile)
            assertEquals(body, IptvStore.cachedSubscriptionSnapshot(context, url))
        } finally {
            file.delete()
        }
    }
}
