package com.omniplayer

import android.Manifest
import android.content.Intent
import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Environment
import android.os.Bundle
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.runBlocking
import com.omniplayer.core.SettingsStore
import com.omniplayer.magnet.LibraryStore
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.StoredVideos
import com.omniplayer.magnet.HistoryEntry
import com.omniplayer.magnet.HistoryStore
import com.omniplayer.magnet.TaskFile
import com.omniplayer.magnet.TorrentTask
import com.omniplayer.magnet.TorrentTasks
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class LifecycleAndTaskDeletionTest {
    @Test fun missingDownloadedTaskFilesDoNotBlockHomeStartup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsStore.prefs(context)
        val oldTasks = prefs.getString("torrent-tasks", "[]") ?: "[]"
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val missingFolder = java.io.File(context.cacheDir, "manually-deleted-$hash")
        missingFolder.deleteRecursively()
        val deletedDownload = JSONObject()
            .put("id", hash)
            .put("source", "magnet:?xt=urn:btih:$hash")
            .put("title", "manually-deleted-fixture")
            .put("folder", missingFolder.absolutePath)
            .put("download", true)
            .put("retainedCache", true)
            .put("selected", JSONArray().put(0))
            .put("files", JSONArray().put(JSONObject().put("index", 0).put("path", "deleted.mp4").put("size", 128).put("done", 64)))
        prefs.edit().putString("torrent-tasks", JSONArray(oldTasks).put(deletedDownload).toString()).commit()
        val main = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            assertEventually("home startup with a manually removed download folder") {
                var initialized = false
                main.onActivity { initialized = it.startupInitializedForTest && !it.isFinishing }
                initialized
            }
            assertTrue("missing-file task data should not block startup", TorrentTasks.tasks.containsKey(hash))
            assertTrue("backing task folder remains absent", !missingFolder.exists())
        } finally {
            main.close()
            TorrentTasks.tasks.remove(hash)
            prefs.edit().putString("torrent-tasks", oldTasks).commit()
        }
    }

    @Test fun explicitDeleteMarkerSurvivesLibraryRefreshUntilDownloadIsRequested() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val source = "magnet:?xt=urn:btih:$hash"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
        val task = TorrentTask(hash, source, "persistent-delete-fixture", folder, download = true).apply {
            selected = setOf(0); complete = true; files = listOf(TaskFile(0, "fixture.mp4", 16, 16))
        }
        TorrentTasks.tasks[hash] = task
        try {
            assertNull(StoredVideos.delete(context, "???", setOf(source), deleteData = false))
            assertTrue(TorrentTasks.wasExplicitlyDeleted(context, hash))
            LibraryStore.updateDownload(context, task.title, source, "????", 8, 16)
            TorrentTasks.persist()
            assertFalse(LibraryStore.readDownloads(context).any { TorrentTasks.taskIdForSource(it.source) == hash })
            assertFalse(org.json.JSONArray(SettingsStore.prefs(context).getString("torrent-tasks", "[]")).let { rows ->
                (0 until rows.length()).any { rows.getJSONObject(it).optString("id") == hash }
            })
            assertEventually("preserve-data task removal") { hash !in TorrentTasks.tasks }
            assertTrue("preserve-data deletion leaves user media in place", folder.exists())
        } finally {
            TorrentTasks.tasks.remove(hash)
            LibraryStore.removeTaskDownloads(context, hash)
            val markers = SettingsStore.prefs(context).getStringSet("explicitly-deleted-task-ids", emptySet()).orEmpty().toMutableSet().also { it.remove(hash) }
            SettingsStore.prefs(context).edit().putStringSet("explicitly-deleted-task-ids", markers).commit()
            folder.deleteRecursively()
        }
    }

    @Test fun downloadActiveStateMatchesControlsAcrossPauseAndResume() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val task = TorrentTask("b".repeat(40), "magnet:?xt=urn:btih:${"b".repeat(40)}", "state-fixture", context.cacheDir, true).apply { queued = false }
        assertTrue(TorrentTasks.isDownloading(task))
        task.paused = true
        assertFalse(TorrentTasks.isDownloading(task))
        task.paused = false
        task.queued = true
        assertFalse(TorrentTasks.isDownloading(task))
        task.queued = false
        assertTrue(TorrentTasks.isDownloading(task))
        task.complete = true
        assertFalse(TorrentTasks.isDownloading(task))
    }

    @Test fun androidMediaPathUsesOmniPlayerFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val path = SettingsStore.durableRoot(context, download = true).absolutePath.replace('\\', '/')
        val expected = if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
            "/Android/media/OmniPlayer/Downloads"
        } else {
            "/Android/media/${context.packageName}/OmniPlayer/Downloads"
        }
        assertTrue("Default download directory must be under $expected: $path", path.contains(expected))
    }

    @Test fun repeatedPlayerExitAndHomeRecreationRemainInteractive() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { (app.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val main = ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java))
        val resumedPlayer = AtomicReference<PlayerActivity?>()
        val resumedHome = AtomicBoolean(main.state.isAtLeast(Lifecycle.State.RESUMED))
        val lifecycleTrace = Collections.synchronizedList(mutableListOf<String>())
        val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) { lifecycleTrace += "created:${activity.javaClass.simpleName}:task=${activity.taskId}" }
            override fun onActivityStarted(activity: Activity) { lifecycleTrace += "started:${activity.javaClass.simpleName}:task=${activity.taskId}" }
            override fun onActivityResumed(activity: Activity) {
                lifecycleTrace += "resumed:${activity.javaClass.simpleName}:task=${activity.taskId}"
                if (activity is PlayerActivity) resumedPlayer.set(activity)
                if (activity is MainActivity) resumedHome.set(true)
            }
            override fun onActivityPaused(activity: Activity) { lifecycleTrace += "paused:${activity.javaClass.simpleName}:task=${activity.taskId}"; if (activity is MainActivity) resumedHome.set(false) }
            override fun onActivityStopped(activity: Activity) { lifecycleTrace += "stopped:${activity.javaClass.simpleName}:task=${activity.taskId}" }
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) { lifecycleTrace += "destroyed:${activity.javaClass.simpleName}:task=${activity.taskId}"; if (activity is PlayerActivity) resumedPlayer.compareAndSet(activity, null) }
        }
        (app.applicationContext as Application).registerActivityLifecycleCallbacks(lifecycleCallbacks)
        try {
            assertEventually("home storage bootstrap") {
                var ready = false
                main.onActivity { ready = it.startupInitializedForTest }
                ready
            }
            repeat(3) {
                main.onActivity { activity ->
                    activity.startActivity(Intent(activity, PlayerActivity::class.java)
                        .putExtra("source", "magnet:?xt=urn:btih:0000000000000000000000000000000000000000")
                        .putExtra("title", "lifecycle-regression-fixture"))
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                assertEventually("player Activity resumed") { resumedPlayer.get() != null }
                // Activity.onResume can run before Android finishes the window
                // transition. Do not close the player or launch the next one
                // until its window owns focus, otherwise the emulator can race
                // a back-stack transition and leave the ActivityScenario in
                // CREATED even though the app stack itself is intact.
                assertEventually("player window focused") { resumedPlayer.get()?.hasWindowFocus() == true }
                InstrumentationRegistry.getInstrumentation().runOnMainSync { resumedPlayer.get()?.finish() }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                main.onActivity { activity ->
                    assertFalse("home Activity finished after player back", activity.isFinishing)
                    assertTrue("home storage bootstrap did not complete", activity.startupInitializedForTest)
                }
                try {
                    assertEventually("home Activity resumed after player back") {
                        resumedHome.get() && main.state.isAtLeast(Lifecycle.State.RESUMED)
                    }
                    assertEventually("home content visible after player back") {
                        var visible = false
                        main.onActivity {
                            val decor = it.window.decorView
                            visible = decor.isShown && decor.width > 0 && decor.height > 0 && !it.isFinishing
                        }
                        visible
                    }
                } catch (failure: AssertionError) {
                    var homeState = "unavailable"
                    runCatching { main.onActivity { homeState = "finishing=${it.isFinishing},task=${it.taskId}" } }
                    throw AssertionError("${failure.message}; scenario=${main.state}; home=$homeState; lifecycle=${lifecycleTrace.toList().joinToString()}", failure)
                }
            }
            main.recreate()
            assertEventually("recreated home storage bootstrap") {
                var ready = false
                main.onActivity { ready = it.startupInitializedForTest }
                ready
            }
        } finally {
            (app.applicationContext as Application).unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
            main.close()
        }
    }

    @Test fun deletedDownloadIsRemovedBeforeTaskCleanupAndCannotBeRestoredByRefresh() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val source = "magnet:?xt=urn:btih:$hash"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
        val task = TorrentTask(hash, source, "delete-refresh-fixture", folder, download = true).apply {
            retainedCache = true
            complete = true
            files = listOf(TaskFile(0, "fixture.mp4", 64, 64))
            selected = setOf(0)
            total = 64
            done = 64
        }
        TorrentTasks.tasks[hash] = task
        LibraryStore.updateDownload(context, task.title, source, "完成", 64, 64)
        try {
            assertNull(StoredVideos.delete(context, "下载", setOf(source), deleteData = true))
            assertTrue(task.clearing || hash !in TorrentTasks.tasks)
            assertFalse(LibraryStore.readDownloads(context).any { TorrentTasks.taskIdForSource(it.source) == hash })
            StoredVideos.sync(context, task)
            assertFalse(LibraryStore.readDownloads(context).any { TorrentTasks.taskIdForSource(it.source) == hash })
            assertEventually("asynchronous task file cleanup") { hash !in TorrentTasks.tasks }
        } finally {
            TorrentTasks.tasks.remove(hash)
            LibraryStore.removeTaskDownloads(context, hash)
            folder.deleteRecursively()
        }
    }

    @Test fun deletingLastSelectedFileRemovesTaskFolderTorrentMetadataPeerCacheAndDownloadHistory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { (context.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        TorrentTasks.initialize(context)
        val hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "").take(40)
        val magnet = "magnet:?xt=urn:btih:$hash"
        val source = "$magnet&so=0&dn=fixture.mp4"
        val folder = SettingsStore.taskFolder(context, download = true, id = hash)
        val metadata = java.io.File(context.filesDir, "$hash.torrent")
        val task = TorrentTask(hash, magnet, "delete-last-file-fixture", folder, download = true).apply {
            files = listOf(TaskFile(0, "fixture.mp4", 64, 64))
            selected = setOf(0)
            complete = true
            total = 64
            done = 64
        }
        folder.mkdirs()
        java.io.File(folder, "fixture.mp4").writeBytes(ByteArray(64) { it.toByte() })
        metadata.writeText("fixture metadata")
        SettingsStore.prefs(context).edit().putString("peers-$hash", "[]").commit()
        TorrentTasks.tasks[hash] = task
        LibraryStore.updateDownload(context, "fixture.mp4", source, "下载完成", 64, 64)
        HistoryStore.record(context, "下载", HistoryEntry("fixture.mp4", source, System.currentTimeMillis()))
        try {
            assertNull(StoredVideos.delete(context, "下载", setOf(source), deleteData = true))
            assertEventually("full cleanup after deleting the last selected file") {
                hash !in TorrentTasks.tasks && !folder.exists() && !metadata.exists() &&
                    !SettingsStore.prefs(context).contains("peers-$hash") &&
                    LibraryStore.readDownloads(context).none { TorrentTasks.taskIdForSource(it.source) == hash } &&
                    HistoryStore.read(context, "下载").none { TorrentTasks.taskIdForSource(it.source) == hash }
            }
        } finally {
            TorrentTasks.tasks.remove(hash)
            LibraryStore.removeTaskDownloads(context, hash)
            LibraryStore.removeTaskCaches(context, hash)
            HistoryStore.removeTaskDownloads(context, hash)
            SettingsStore.prefs(context).edit().remove("peers-$hash").apply()
            folder.deleteRecursively()
            metadata.delete()
        }
    }

    private fun assertEventually(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue("Timed out waiting for $label", condition())
    }
}
