package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.content.ContextWrapper
import com.omniplayer.core.AppUpdater
import com.omniplayer.core.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class UpdateInstallReconcileTest {
    @Test fun oldUpdateArtifactsMoveIntoSharedDownloadsDirectory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "update-directory-migration").apply { deleteRecursively(); mkdirs() }
        val testContext = object : ContextWrapper(context) {
            override fun getExternalFilesDir(type: String?): File = root
            override fun getSharedPreferences(name: String, mode: Int) =
                context.getSharedPreferences("update-directory-migration", mode)
        }
        val prefs = SettingsStore.prefs(testContext)
        val legacy = File(root, "Download")
        val name = "OmniPlayer-0.5.74.apk"
        val apk = File(legacy, name).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 3, 5, 7)) }
        File(legacy, "$name.part").writeBytes(byteArrayOf(2, 4, 6, 8))
        try {
            prefs.edit().putString("pending-update-apk", apk.absolutePath)
                .putString("update-apk-path", apk.absolutePath).commit()

            AppUpdater.migrateLegacyUpdateDirectory(testContext)

            val migratedApk = File(root, "Downloads/$name")
            assertTrue(migratedApk.isFile)
            assertTrue(File(root, "Downloads/$name.part").isFile)
            assertFalse(legacy.exists())
            assertEquals(migratedApk.absolutePath, prefs.getString("pending-update-apk", null))
            assertEquals(migratedApk.absolutePath, prefs.getString("update-apk-path", null))
            assertTrue(migratedApk.readBytes().contentEquals(byteArrayOf(1, 3, 5, 7)))
        } finally {
            root.deleteRecursively()
            prefs.edit().clear().commit()
        }
    }

    @Test fun alreadyInstalledVersionClearsInstallerAndSuppressesRepeatPrompt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val oldVersion = prefs.getString("update-version", null)
        val oldState = prefs.getString("update-state", null)
        val oldPending = prefs.getString("pending-update-apk", null)
        val oldPath = prefs.getString("update-apk-path", null)
        val oldUrl = prefs.getString("update-url", null)
        val oldNotes = prefs.getString("update-notes", null)
        val oldBytes = prefs.getLong("update-bytes", 0L)
        val oldTotal = prefs.getLong("update-total", 0L)
        val currentVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty().removePrefix("v")
        val apk = File(context.cacheDir, "already-installed-update.apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val part = File(apk.parentFile, apk.name + ".part").apply { writeBytes(byteArrayOf(4, 5)) }
        try {
            prefs.edit().putString("update-version", currentVersion).putString("update-state", "ready")
                .putString("pending-update-apk", apk.absolutePath).putString("update-apk-path", apk.absolutePath)
                .putString("update-url", "https://example.invalid/update.apk").putString("update-notes", "test").commit()

            assertTrue(AppUpdater.reconcileInstalledUpdate(context))
            assertFalse(apk.exists())
            assertFalse(part.exists())
            assertEquals("installed", prefs.getString("update-state", null))
            assertNull(prefs.getString("pending-update-apk", null))
            assertNull(prefs.getString("update-apk-path", null))
            assertNull(prefs.getString("update-url", null))
            assertNull(prefs.getString("update-version", null))
            assertFalse(AppUpdater.reconcileInstalledUpdate(context))
        } finally {
            apk.delete(); part.delete()
            val edit = prefs.edit()
            fun restore(key: String, value: String?) { if (value == null) edit.remove(key) else edit.putString(key, value) }
            restore("update-version", oldVersion); restore("update-state", oldState)
            restore("pending-update-apk", oldPending); restore("update-apk-path", oldPath)
            restore("update-url", oldUrl); restore("update-notes", oldNotes)
            edit.putLong("update-bytes", oldBytes).putLong("update-total", oldTotal)
            edit.commit()
        }
    }

    @Test fun newerTargetKeepsReadyInstallerForUserConfirmation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val oldVersion = prefs.getString("update-version", null)
        val oldState = prefs.getString("update-state", null)
        val oldPending = prefs.getString("pending-update-apk", null)
        val oldPath = prefs.getString("update-apk-path", null)
        val oldUrl = prefs.getString("update-url", null)
        val oldNotes = prefs.getString("update-notes", null)
        val oldBytes = prefs.getLong("update-bytes", 0L)
        val oldTotal = prefs.getLong("update-total", 0L)
        val current = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty().removePrefix("v")
        val apk = File(context.cacheDir, "OmniPlayer-99.0.0.apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            prefs.edit().putString("update-version", "99.0.0").putString("update-state", "ready")
                .putString("pending-update-apk", apk.absolutePath).putString("update-apk-path", apk.absolutePath).commit()
            assertFalse(AppUpdater.reconcileInstalledUpdate(context))
            assertTrue(apk.isFile)
            assertEquals("ready", prefs.getString("update-state", null))
        } finally {
            apk.delete()
            val edit = prefs.edit()
            fun restore(key: String, value: String?) { if (value == null) edit.remove(key) else edit.putString(key, value) }
            restore("update-version", oldVersion); restore("update-state", oldState)
            restore("pending-update-apk", oldPending); restore("update-apk-path", oldPath)
            restore("update-url", oldUrl); restore("update-notes", oldNotes)
            edit.putLong("update-bytes", oldBytes).putLong("update-total", oldTotal)
            edit.commit()
        }
    }

    @Test fun missingInstallerCleanupNeverDeletesDownloadsCachesOrFavorites() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val retainedKeys = listOf("download-path", "cache-path", "favorite-entries", "cache-entries", "torrent-tasks")
        val retainedValues = retainedKeys.associateWith { prefs.getString(it, null) }
        val oldUpdateState = prefs.getString("update-state", null)
        val oldPending = prefs.getString("pending-update-apk", null)
        val oldPath = prefs.getString("update-apk-path", null)
        val mediaRoot = context.getExternalFilesDir(null) ?: context.filesDir
        val mediaFile = File(mediaRoot, "Downloads/retention-check.dat").apply {
            parentFile!!.mkdirs()
            writeBytes(byteArrayOf(2, 4, 6, 8))
        }
        val missingApk = File(context.filesDir, "uninstalled/OmniPlayer-99.0.0.apk")
        try {
            prefs.edit().putString("download-path", File(mediaRoot, "Downloads").absolutePath)
                .putString("cache-path", File(mediaRoot, "Cache").absolutePath)
                .putString("favorite-entries", "favorite-preserved")
                .putString("cache-entries", "cache-preserved")
                .putString("torrent-tasks", "tasks-preserved")
                .putString("update-state", "ready").putString("pending-update-apk", missingApk.absolutePath)
                .putString("update-apk-path", missingApk.absolutePath).commit()

            assertTrue(AppUpdater.reconcileMissingUpdateArtifact(context))
            assertTrue(mediaFile.isFile)
            assertEquals("favorite-preserved", prefs.getString("favorite-entries", null))
            assertEquals("cache-preserved", prefs.getString("cache-entries", null))
            assertEquals("tasks-preserved", prefs.getString("torrent-tasks", null))
            assertEquals("idle", prefs.getString("update-state", null))
        } finally {
            mediaFile.delete()
            retainedValues.forEach { (key, value) ->
                if (value == null) prefs.edit().remove(key).apply() else prefs.edit().putString(key, value).apply()
            }
            fun restore(key: String, value: String?) { if (value == null) prefs.edit().remove(key).apply() else prefs.edit().putString(key, value).apply() }
            restore("update-state", oldUpdateState); restore("pending-update-apk", oldPending); restore("update-apk-path", oldPath)
        }
    }
}
