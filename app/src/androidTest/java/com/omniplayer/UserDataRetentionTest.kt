package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.SettingsStore
import com.omniplayer.core.UserDataBackup
import org.junit.Assert.assertNotNull
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UserDataRetentionTest {
    @Test fun retentionAcrossReinstall() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val phase = InstrumentationRegistry.getArguments().getString("retentionPhase") ?: return
        val prefs = SettingsStore.prefs(context)
        val download = File(SettingsStore.durableRoot(context, download = true), "OmniPlayerTasks/ci-retention")
        val cache = File(SettingsStore.durableRoot(context, download = false), "OmniPlayerTasks/ci-retention")
        val legacyBase = context.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES) ?: context.filesDir
        val legacyDownloadRoot = File(legacyBase, "Downloads")
        val legacyCacheRoot = File(legacyBase, "Cache")
        val media = File(download, "download-marker.dat")
        val cached = File(cache, "cache-marker.dat")
        val playlist = File(context.filesDir, "iptv-sources/ci-retention.m3u")
        if (phase == "seed") {
            SettingsStore.durableRoot(context, download = true).deleteRecursively()
            SettingsStore.durableRoot(context, download = false).deleteRecursively()
            prefs.edit().putString("download-path", legacyDownloadRoot.absolutePath)
                .putString("cache-path", legacyCacheRoot.absolutePath).commit()
            File(legacyDownloadRoot, "OmniPlayerTasks/ci-retention").mkdirs()
            File(legacyCacheRoot, "OmniPlayerTasks/ci-retention").mkdirs()
            File(legacyDownloadRoot, "OmniPlayerTasks/ci-retention/download-marker.dat").writeBytes(byteArrayOf(11, 22, 33, 44))
            File(legacyCacheRoot, "OmniPlayerTasks/ci-retention/cache-marker.dat").writeBytes(byteArrayOf(55, 66, 77, 88))
            assertEquals(SettingsStore.durableRoot(context, download = true).canonicalPath, SettingsStore.root(context, download = true).canonicalPath)
            assertEquals(SettingsStore.durableRoot(context, download = false).canonicalPath, SettingsStore.root(context, download = false).canonicalPath)
            download.mkdirs(); cache.mkdirs()
            playlist.apply { parentFile!!.mkdirs(); writeText("#EXTM3U\n#EXTINF:-1,Retention test\nhttps://example.invalid/live.m3u8\n") }
            prefs.edit().putString("favorite-entries", "reinstall-favorite-marker")
                .putString("cache-entries", "reinstall-cache-marker")
                .putString("download-entries", "reinstall-download-marker").commit()
            assertTrue(UserDataBackup.snapshot(context) > 0)
        } else if (phase == "verify") {
            assertEquals("reinstall-favorite-marker", prefs.getString("favorite-entries", null))
            assertEquals("reinstall-cache-marker", prefs.getString("cache-entries", null))
            assertEquals("reinstall-download-marker", prefs.getString("download-entries", null))
            assertNotNull(media.takeIf { it.isFile })
            assertNotNull(cached.takeIf { it.isFile })
            assertTrue(playlist.isFile)
            assertTrue(playlist.readText().contains("Retention test"))
            assertEquals(listOf<Byte>(11, 22, 33, 44), media.readBytes().toList())
            assertEquals(listOf<Byte>(55, 66, 77, 88), cached.readBytes().toList())
            media.delete(); cached.delete()
            playlist.delete(); playlist.parentFile?.delete()
            download.delete(); cache.delete()
            prefs.edit().remove("favorite-entries").remove("cache-entries").remove("download-entries").commit()
            UserDataBackup.snapshot(context)
        } else {
            throw AssertionError("Unknown retention test phase: $phase")
        }
    }

    @Test fun defaultBtFoldersAreOutsideAppPrivateExternalFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val privateExternal = context.getExternalFilesDir(null)?.canonicalFile
        val downloads = SettingsStore.durableRoot(context, download = true).canonicalFile
        val caches = SettingsStore.durableRoot(context, download = false).canonicalFile

        val sharedRoot = File(android.os.Environment.getExternalStorageDirectory(), "Android/media/com.OmniPlayer").canonicalFile
        assertEquals(File(sharedRoot, "Downloads").canonicalPath, downloads.path)
        assertEquals(File(sharedRoot, "Cache").canonicalPath, caches.path)
        assertFalse(downloads.path.startsWith(privateExternal?.path.orEmpty()))
        assertFalse(caches.path.startsWith(privateExternal?.path.orEmpty()))
    }

    @Test fun recoverySnapshotUsesComOmniPlayerProductFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val marker = "ci-recovery-root-${System.nanoTime()}"
        val target = File(
            android.os.Environment.getExternalStorageDirectory(),
            "Android/media/com.OmniPlayer/Recovery/shared_prefs/player-settings.xml"
        )
        try {
            prefs.edit().putString(marker, "saved").commit()
            assertTrue("preference snapshot should be written", UserDataBackup.snapshot(context) > 0)
            assertTrue("recovery copy must be inside Android/media/com.OmniPlayer", target.isFile)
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
        val oldDownload = prefs.getString("download-path", null)
        val oldCache = prefs.getString("cache-path", null)
        val oldDownloadLegacy = prefs.getString("download-path-legacy", null)
        val oldCacheLegacy = prefs.getString("cache-path-legacy", null)
        val root = File(context.cacheDir, "retention-rebase-${System.nanoTime()}")
        val legacyDownload = File(root, "legacy/Downloads")
        val legacyCache = File(root, "legacy/Cache")
        val durableDownload = File(root, "durable/Downloads")
        val durableCache = File(root, "durable/Cache")
        try {
            prefs.edit().putString("download-path", durableDownload.absolutePath).putString("download-path-legacy", legacyDownload.absolutePath)
                .putString("cache-path", durableCache.absolutePath).putString("cache-path-legacy", legacyCache.absolutePath).commit()
            assertEquals(File(durableDownload, "OmniPlayerTasks/abc").canonicalPath,
                SettingsStore.durableTaskPath(context, File(legacyDownload, "OmniPlayerTasks/abc").absolutePath).canonicalPath)
            assertEquals(File(durableCache, "OmniPlayerTasks/def").canonicalPath,
                SettingsStore.durableTaskPath(context, File(legacyCache, "OmniPlayerTasks/def").absolutePath).canonicalPath)
        } finally {
            fun restore(key: String, value: String?) { if (value == null) prefs.edit().remove(key).apply() else prefs.edit().putString(key, value).apply() }
            restore("download-path", oldDownload); restore("cache-path", oldCache)
            restore("download-path-legacy", oldDownloadLegacy); restore("cache-path-legacy", oldCacheLegacy)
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
