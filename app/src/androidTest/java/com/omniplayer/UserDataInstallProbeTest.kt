package com.omniplayer

import android.content.Context
import android.os.Environment
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.SettingsStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Platform-only probe so the same test APK can seed data into the previous app version. */
@RunWith(AndroidJUnit4::class)
class UserDataInstallProbeTest {
    @Test fun installationDataProbe() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val phase = InstrumentationRegistry.getArguments().getString("retentionPhase") ?: return
        val prefs = context.getSharedPreferences("player-settings", Context.MODE_PRIVATE)
        val playlist = File(context.filesDir, "iptv-sources/install-probe.m3u")

        when (phase) {
            "seed-previous" -> {
                val oldBase = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
                val oldDownload = File(oldBase, "Downloads")
                val oldCache = File(oldBase, "Cache")
                File(oldDownload, "OmniPlayerTasks/install-probe").mkdirs()
                File(oldCache, "OmniPlayerTasks/install-probe").mkdirs()
                File(oldDownload, "OmniPlayerTasks/install-probe/downloaded.bin").writeBytes(byteArrayOf(13, 26, 39))
                File(oldCache, "OmniPlayerTasks/install-probe/cached.bin").writeBytes(byteArrayOf(52, 65, 78))
                playlist.apply { parentFile!!.mkdirs(); writeText("#EXTM3U\n#EXTINF:-1,Upgrade probe\nhttps://example.invalid/probe.m3u8\n") }
                prefs.edit().putString("download-path", oldDownload.absolutePath)
                    .putString("cache-path", oldCache.absolutePath)
                    .putString("favorite-entries", "install-probe-favorite")
                    .putString("cache-entries", "install-probe-cache")
                    .putString("download-entries", "install-probe-download").commit()
            }
            "verify-upgrade", "verify-reinstall" -> {
                // The same instrumentation APK also seeds v0.4.20. Keep calls to
                // APIs introduced in v0.4.23 inside the new-version branch so
                // the probe can run against the old target APK.
                val durableDownload = File(SettingsStore.durableRoot(context, download = true), "OmniPlayerTasks/install-probe")
                val durableCache = File(SettingsStore.durableRoot(context, download = false), "OmniPlayerTasks/install-probe")
                val downloadedFile = File(durableDownload, "downloaded.bin")
                val cachedFile = File(durableCache, "cached.bin")
                val resolvedDownload = SettingsStore.root(context, download = true)
                val resolvedCache = SettingsStore.root(context, download = false)
                val resolvedDownloadedFile = File(resolvedDownload, "OmniPlayerTasks/install-probe/downloaded.bin")
                val resolvedCachedFile = File(resolvedCache, "OmniPlayerTasks/install-probe/cached.bin")
                val storageState = Environment.getExternalStorageState(context.externalMediaDirs.first())
                println("RETENTION_PROBE phase=$phase storage=$storageState downloadRoot=${resolvedDownload.absolutePath} cacheRoot=${resolvedCache.absolutePath} expectedDownload=${durableDownload.absolutePath} expectedCache=${durableCache.absolutePath} durableDownloadExists=${downloadedFile.isFile} durableCacheExists=${cachedFile.isFile} resolvedDownloadExists=${resolvedDownloadedFile.isFile} resolvedCacheExists=${resolvedCachedFile.isFile} legacyBase=${context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.absolutePath}")
                if (phase == "verify-reinstall") {
                    val deadline = SystemClock.elapsedRealtime() + 15_000L
                    while (!playlist.isFile && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
                }
                assertTrue("downloaded file missing after $phase; resolved=${resolvedDownload.absolutePath}; durable=${durableDownload.absolutePath}; legacy=${context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.absolutePath}", resolvedDownloadedFile.isFile)
                assertTrue("cached file missing after $phase; resolved=${resolvedCache.absolutePath}; durable=${durableCache.absolutePath}", resolvedCachedFile.isFile)
                assertTrue("download root was not migrated to durable storage: ${resolvedDownload.absolutePath}", resolvedDownloadedFile.canonicalFile == downloadedFile.canonicalFile)
                assertTrue("cache root was not migrated to durable storage: ${resolvedCache.absolutePath}", resolvedCachedFile.canonicalFile == cachedFile.canonicalFile)
                assertEquals(listOf<Byte>(13, 26, 39), downloadedFile.readBytes().toList())
                assertEquals(listOf<Byte>(52, 65, 78), cachedFile.readBytes().toList())
                assertTrue(playlist.isFile && playlist.readText().contains("Upgrade probe"))
                assertEquals("install-probe-favorite", prefs.getString("favorite-entries", null))
                assertEquals("install-probe-cache", prefs.getString("cache-entries", null))
                assertEquals("install-probe-download", prefs.getString("download-entries", null))
                assertEquals(durableDownload.parentFile!!.parentFile!!.absolutePath,
                    File(prefs.getString("download-path", "")!!).absolutePath)
                // Simulate the normal app lifecycle snapshot before the uninstall phase.
                runCatching {
                    val type = Class.forName("com.omniplayer.core.UserDataBackup")
                    val instance = type.getField("INSTANCE").get(null)
                    type.getMethod("snapshot", Context::class.java).invoke(instance, context)
                }.getOrElse { throw AssertionError("Could not snapshot user data before uninstall", it) }
                if (phase == "verify-reinstall") {
                    downloadedFile.delete(); cachedFile.delete()
                    durableDownload.delete(); durableCache.delete()
                    playlist.delete(); playlist.parentFile?.delete()
                    prefs.edit().remove("favorite-entries").remove("cache-entries").remove("download-entries").commit()
                    // Refresh the recovery copy without linking this probe to new-version classes.
                    runCatching {
                        val type = Class.forName("com.omniplayer.core.UserDataBackup")
                        val instance = type.getField("INSTANCE").get(null)
                        type.getMethod("snapshot", Context::class.java).invoke(instance, context)
                    }
                }
            }
            else -> throw AssertionError("Unknown retention phase: $phase")
        }
    }
}
