package com.omniplayer.magnet

import com.omniplayer.core.SettingsStore
import com.omniplayer.magnet.engine.PersistedTaskPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRestorePolicyTest {
    @Test fun persistedTaskMustMatchMagnetIdentityAndSupportedScheme() {
        val hash = "2362347540B27D8A4142AF2BBE0A071F26A3B7A1"
        assertTrue(PersistedTaskPolicy.validIdentity(hash.lowercase(), "magnet:?xt=urn:btih:$hash"))
        assertFalse(PersistedTaskPolicy.validIdentity("a".repeat(40), "magnet:?xt=urn:btih:$hash"))
        assertFalse(PersistedTaskPolicy.validIdentity(hash, "javascript:alert(1)"))
    }

    @Test fun legacyDownloadFolderSpellingsAreRecognizedCaseInsensitively() {
        assertTrue(SettingsStore.isLegacyDownloadFolderName("FreeMagnetPlayer"))
        assertTrue(SettingsStore.isLegacyDownloadFolderName("FreeMangnetPlayer"))
        assertTrue(SettingsStore.isLegacyDownloadFolderName("FreeMangetPlayer"))
        assertFalse(SettingsStore.isLegacyDownloadFolderName("OmniPlayer"))
    }
}
