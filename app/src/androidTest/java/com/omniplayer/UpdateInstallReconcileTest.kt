package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
}
