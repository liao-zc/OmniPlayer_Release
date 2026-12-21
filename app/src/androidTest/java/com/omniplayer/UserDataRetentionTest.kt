package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.core.SettingsStore
import com.omniplayer.core.UserDataBackup
import com.omniplayer.magnet.MagnetSettingsStore
import com.omniplayer.magnet.MagnetStoragePaths
import org.junit.Assert.assertNotNull
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UserDataRetentionTest {
    @Test fun appOwnedDataAndSettingsRemainStableAcrossRootResolution() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val magnetPrefs = MagnetSettingsStore.prefs(context)
        val oldDownload = magnetPrefs.getString("download-path", null)
        val oldCache = magnetPrefs.getString("cache-path", null)
        val markerKey = "ci-stable-data-marker"
        val oldMarker = prefs.getString(markerKey, null)
        val downloadRoot = SettingsStore.durableRoot(context, download = true)
        val featureDownloadRoot = File(context.getExternalFilesDir(null), "Downloads/magnet")
        val cacheRoot = SettingsStore.durableRoot(context, download = false)
        val downloadMarker = File(downloadRoot, "OmniPlayerTasks/stable-path-probe/download.bin")
        val migratedDownloadMarker = File(featureDownloadRoot, "OmniPlayerTasks/stable-path-probe/download.bin")
        val cacheMarker = File(cacheRoot, "OmniPlayerTasks/stable-path-probe/cache.bin")
        val migratedCacheMarker = File(context.getExternalFilesDir(null), "Cache/magnet/OmniPlayerTasks/stable-path-probe/cache.bin")
        try {
            magnetPrefs.edit().putString("download-path", downloadRoot.absolutePath)
                .putString("cache-path", cacheRoot.absolutePath).commit()
            prefs.edit().putString(markerKey, "retained").commit()
            downloadMarker.apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 4, 9, 16)) }
            cacheMarker.apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(2, 8, 18, 32)) }
            repeat(3) {
                assertEquals(featureDownloadRoot.canonicalPath, MagnetStoragePaths.root(context, download = true).canonicalPath)
                assertEquals(File(context.getExternalFilesDir(null), "Cache/magnet").canonicalPath, MagnetStoragePaths.root(context, download = false).canonicalPath)
                assertEquals("retained", prefs.getString(markerKey, null))
                assertEquals(listOf<Byte>(1, 4, 9, 16), migratedDownloadMarker.readBytes().toList())
                assertEquals(listOf<Byte>(2, 8, 18, 32), migratedCacheMarker.readBytes().toList())
            }
        } finally {
            downloadMarker.delete(); migratedDownloadMarker.delete(); cacheMarker.delete(); migratedCacheMarker.delete()
            downloadMarker.parentFile?.delete(); migratedDownloadMarker.parentFile?.delete(); cacheMarker.parentFile?.delete(); migratedCacheMarker.parentFile?.delete()
            fun restore(key: String, value: String?) {
                if (value == null) prefs.edit().remove(key).apply() else prefs.edit().putString(key, value).apply()
            }
            fun restoreMagnet(key: String, value: String?) {
                if (value == null) magnetPrefs.edit().remove(key).apply() else magnetPrefs.edit().putString(key, value).apply()
            }
            restoreMagnet("download-path", oldDownload); restoreMagnet("cache-path", oldCache)
            restore(markerKey, oldMarker)
        }
    }

    @Test fun defaultBtFoldersAreInsideOmniPlayerAppDataFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val privateExternal = context.getExternalFilesDir(null)?.canonicalFile
        val downloads = MagnetStoragePaths.root(context, download = true).canonicalFile
        val networkDownloads = File(FeatureDownloadDirectories.path(context, "network")).canonicalFile
        val movieDownloads = File(FeatureDownloadDirectories.path(context, "movie")).canonicalFile
        val caches = MagnetStoragePaths.root(context, download = false).canonicalFile

        assertNotNull("Android/data/<applicationId>/files should be available", privateExternal)
        val downloadsRoot = File(privateExternal, "Downloads")
        assertEquals(File(downloadsRoot, "magnet").canonicalPath, downloads.path)
        assertEquals(File(downloadsRoot, "network").canonicalPath, networkDownloads.path)
        assertEquals(File(downloadsRoot, "movie").canonicalPath, movieDownloads.path)
        assertEquals(File(privateExternal, "Cache/magnet").canonicalPath, caches.path)
        assertTrue(privateExternal!!.path.replace('\\', '/').contains("/Android/data/com.OmniPlayer/files"))
    }

    @Test fun recoverySnapshotUsesComOmniPlayerProductFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val marker = "ci-recovery-root-${System.nanoTime()}"
        val target = File(context.getExternalFilesDir(null) ?: context.filesDir, "Recovery/shared_prefs/player-settings.xml")
        try {
            prefs.edit().putString(marker, "saved").commit()
            assertTrue("preference snapshot should be written", UserDataBackup.snapshot(context) > 0)
            assertTrue("recovery copy must be inside Android/data/com.OmniPlayer/files", target.isFile)
            assertTrue(target.readText().contains(marker))
        } finally {
            prefs.edit().remove(marker).commit()
            UserDataBackup.snapshot(context)
        }
    }

    @Test fun cacheAndDownloadFoldersMoveWithoutLosingTheirContents() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "retention-move-${System.nanoTime()}")

        try {
            listOf("Downloads", "Cache").forEach { name ->
                val source = File(root, "old-$name/OmniPlayerTasks/sample")
                val target = File(root, "shared/$name")
                File(source, "episode.mkv").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 3, 5, 7)) }
                assertTrue(SettingsStore.relocateDirectory(File(root, "old-$name"), target))
                assertFalse(File(root, "old-$name").exists())
                assertEquals(listOf<Byte>(1, 3, 5, 7), File(target, "OmniPlayerTasks/sample/episode.mkv").readBytes().toList())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun destinationCollisionNeverDeletesTheLegacyCopy() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "retention-collision-${System.nanoTime()}")
        val source = File(root, "legacy/file.bin")
        val target = File(root, "durable/file.bin")
        try {
            source.parentFile!!.mkdirs(); target.parentFile!!.mkdirs()
            source.writeBytes(byteArrayOf(1, 2, 3))
            target.writeBytes(byteArrayOf(9, 8, 7))
            assertFalse(SettingsStore.relocateDirectory(source.parentFile!!, target.parentFile!!))
            assertEquals(listOf<Byte>(1, 2, 3), source.readBytes().toList())
            assertEquals(listOf<Byte>(9, 8, 7), target.readBytes().toList())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun persistedTaskPathsFollowTheRecordedLegacyRoot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val magnetPrefs = MagnetSettingsStore.prefs(context)
        val oldDownload = magnetPrefs.getString("download-path", null)
        val oldCache = magnetPrefs.getString("cache-path", null)
        val oldDownloadLegacy = magnetPrefs.getString("download-path-legacy", null)
        val oldCacheLegacy = magnetPrefs.getString("cache-path-legacy", null)
        val root = File(context.cacheDir, "retention-rebase-${System.nanoTime()}")
        val legacyDownload = File(root, "legacy/Downloads")
        val legacyCache = File(root, "legacy/Cache")
        val durableDownload = File(root, "durable/Downloads")
        val durableCache = File(root, "durable/Cache")
        try {
            magnetPrefs.edit().putString("download-path", durableDownload.absolutePath).putString("download-path-legacy", legacyDownload.absolutePath)
                .putString("cache-path", durableCache.absolutePath).putString("cache-path-legacy", legacyCache.absolutePath).commit()
            assertEquals(File(durableDownload, "OmniPlayerTasks/abc").canonicalPath,
                MagnetStoragePaths.durableTaskPath(context, File(legacyDownload, "OmniPlayerTasks/abc").absolutePath).canonicalPath)
            assertEquals(File(durableCache, "OmniPlayerTasks/def").canonicalPath,
                MagnetStoragePaths.durableTaskPath(context, File(legacyCache, "OmniPlayerTasks/def").absolutePath).canonicalPath)
        } finally {
            fun restore(key: String, value: String?) { if (value == null) prefs.edit().remove(key).apply() else prefs.edit().putString(key, value).apply() }
            magnetPrefs.edit().remove("download-path").remove("cache-path").commit()
            if (oldDownload != null) magnetPrefs.edit().putString("download-path", oldDownload).apply()
            if (oldCache != null) magnetPrefs.edit().putString("cache-path", oldCache).apply()
            if (oldDownloadLegacy != null) magnetPrefs.edit().putString("download-path-legacy", oldDownloadLegacy).apply()
            if (oldCacheLegacy != null) magnetPrefs.edit().putString("cache-path-legacy", oldCacheLegacy).apply()
            root.deleteRecursively()
        }
    }

    @Test fun preferenceSnapshotRestoresMissingFilesWithoutOverwritingCurrentData() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "retention-backup-${System.nanoTime()}").apply { mkdirs() }
        val source = File(root, "player-settings.xml").apply { writeText("<map><string name=\"theme\">dark</string></map>") }
        val restored = File(root, "restored/player-settings.xml")
        val current = File(root, "current/player-settings.xml").apply { parentFile!!.mkdirs(); writeText("current") }

        try {
            assertTrue(UserDataBackup.copyAtomically(source, restored, overwrite = false))
            assertEquals(source.readText(), restored.readText())
            assertFalse(UserDataBackup.copyAtomically(source, current, overwrite = false))
            assertEquals("current", current.readText())
            assertTrue(UserDataBackup.copyAtomically(source, current, overwrite = true))
            assertEquals(source.readText(), current.readText())
        } finally {
            root.deleteRecursively()
        }
    }
}
