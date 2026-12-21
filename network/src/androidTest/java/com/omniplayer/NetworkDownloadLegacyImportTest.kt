package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.media.MediaDownloads
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class NetworkDownloadLegacyImportTest {
    @Test fun legacyImportKeepsFeatureIdentityAndAddressRefreshContext() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val migrationId = "migration-test-${UUID.randomUUID()}"
        val taskId = UUID.randomUUID().toString()
        val legacyName = "legacy-downloads-$migrationId"
        val current = context.getSharedPreferences("media-downloads", 0)
        val legacy = context.getSharedPreferences(legacyName, 0)
        val keys = listOf("tasks", "deleted-completed-tasks", "legacy-store-migrated-$migrationId")
        val previous = keys.associateWith { key ->
            when (key) {
                "legacy-store-migrated-$migrationId" -> current.getBoolean(key, false)
                else -> current.getString(key, null)
            }
        }
        try {
            current.edit().remove("legacy-store-migrated-$migrationId").commit()
            legacy.edit().putString("tasks", JSONArray().put(JSONObject()
                .put("id", taskId)
                .put("title", "legacy episode")
                .put("url", "https://media.example/video.m3u8")
                .put("path", "media-cache://$taskId")
                .put("site", "legacy source")
                .put("created", 1234L)
                .put("status", "queued")
                .put("rootPath", "/tmp/media")
                .put("headers", JSONObject().put("Referer", "https://page.example/"))
                .put("category", "")
                .put("refreshContext", JSONObject()
                    .put("siteId", "site-id")
                    .put("episodeId", "episode-id")
                    .put("episodeTitle", "episode title")
                    .put("episodePageUrl", "https://page.example/episode")
                    .put("seriesTitle", "series title"))
            ).toString()).putString("deleted-completed-tasks", "[]").commit()

            MediaDownloads.importLegacyStore(context, legacyName, migrationId)

            val imported = MediaDownloads.list(context).first { it.id == taskId }
            assertEquals(migrationId, imported.featureId)
            assertEquals("https://page.example/episode", imported.refreshContext?.episodePageUrl)
            assertEquals("https://page.example/", imported.headers["Referer"])
            assertNotNull(imported.refreshContext)
        } finally {
            current.edit().remove("legacy-store-migrated-$migrationId").commit()
            previous.forEach { (key, value) ->
                val editor = current.edit()
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    else -> editor.remove(key)
                }
                editor.commit()
            }
            legacy.edit().clear().commit()
        }
    }
}
