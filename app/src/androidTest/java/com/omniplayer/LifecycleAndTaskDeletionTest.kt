package com.omniplayer

import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import com.omniplayer.core.SettingsStore
import com.omniplayer.magnet.LibraryStore
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.StoredVideos
import com.omniplayer.magnet.TaskFile
import com.omniplayer.magnet.TorrentTask
import com.omniplayer.magnet.TorrentTasks
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LifecycleAndTaskDeletionTest {
    @Test fun repeatedPlayerExitAndHomeRecreationRemainInteractive() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { (app.applicationContext as OmniPlayerApplication).awaitStorageBootstrap() }
        val main = ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java))
        try {
            assertEventually("home storage bootstrap") {
                var ready = false
                main.onActivity { ready = it.startupInitializedForTest }
                ready
            }
            repeat(3) {
                main.onActivity { activity ->
                    activity.startActivity(Intent(activity, PlayerActivity::class.java).putExtra("source", "invalid"))
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                main.onActivity { activity ->
                    assertFalse(activity.isFinishing)
                    assertTrue(activity.startupInitializedForTest)
                    assertTrue(activity.window.decorView.isShown)
                }
            }
            main.recreate()
            assertEventually("recreated home storage bootstrap") {
                var ready = false
                main.onActivity { ready = it.startupInitializedForTest }
                ready
            }
        } finally {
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

    private fun assertEventually(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue("Timed out waiting for $label", condition())
    }
}
