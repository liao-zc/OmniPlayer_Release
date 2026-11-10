package com.omniplayer

import com.omniplayer.magnet.model.*

import com.omniplayer.core.SettingsStore
import com.omniplayer.core.UpdateTransferPolicy
import com.omniplayer.magnet.model.PersistedTaskPolicy
import com.omniplayer.magnet.LibraryStore
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
class LegacyTaskAndDownloadPolicyTest {
    @Test fun oldDefaultFolderSpellingsAreMigratedToOmniPlayer() {
        assertTrue(SettingsStore.isLegacyDownloadFolderName("FreeMangnetPlayer"))
        assertTrue(SettingsStore.isLegacyDownloadFolderName("FreeMagnetPlayer"))
        assertFalse(SettingsStore.isLegacyDownloadFolderName("OmniPlayer"))
    }

    @Test fun restoredTaskMustMatchItsPersistedMagnetHash() {
        val hash = "2362347540B27D8A4142AF2BBE0A071F26A3B7A1"
        assertTrue(PersistedTaskPolicy.validIdentity(hash.lowercase(), "magnet:?xt=urn:btih:$hash"))
        assertFalse(PersistedTaskPolicy.validIdentity("a".repeat(40), "magnet:?xt=urn:btih:$hash"))
        assertFalse(PersistedTaskPolicy.validIdentity(hash.lowercase(), "not-a-resource"))
    }

    @Test fun transientNetworkResponsesAreRetriedAndPermanentClientErrorsAreNot() {
        assertTrue(UpdateTransferPolicy.isRetryableStatus(408))
        assertTrue(UpdateTransferPolicy.isRetryableStatus(429))
        assertTrue(UpdateTransferPolicy.isRetryableStatus(503))
        assertFalse(UpdateTransferPolicy.isRetryableStatus(404))
    }

    @Test fun orphanedAndDuplicateDownloadRowsArePruned() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val before = prefs.all
        val hash = "2362347540B27D8A4142AF2BBE0A071F26A3B7A1"
        val source = "magnet:?xt=urn:btih:$hash&so=0"
        try {
            val rows = JSONArray()
                .put(JSONObject().put("title", "valid").put("source", source).put("time", 1L))
                .put(JSONObject().put("title", "duplicate").put("source", source).put("time", 2L))
                .put(JSONObject().put("title", "orphan").put("source", "magnet:?xt=urn:btih:${"a".repeat(40)}&so=0").put("time", 3L))
            prefs.edit().putString("download-entries", rows.toString()).commit()
            LibraryStore.pruneOrphanDownloads(context, setOf(hash.lowercase()))
            assertEquals(listOf(source), LibraryStore.readDownloads(context).map { it.source })
        } finally {
            prefs.edit().clear().apply()
            val restore = prefs.edit()
            before.forEach { (key, value) -> when (value) {
                is String -> restore.putString(key, value)
                is Boolean -> restore.putBoolean(key, value)
                is Int -> restore.putInt(key, value)
                is Long -> restore.putLong(key, value)
                is Float -> restore.putFloat(key, value)
                is Set<*> -> restore.putStringSet(key, value.filterIsInstance<String>().toSet())
            } }
            restore.commit()
        }
    }
}
