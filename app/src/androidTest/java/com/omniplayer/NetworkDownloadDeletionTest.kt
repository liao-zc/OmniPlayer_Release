package com.omniplayer

import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkDownloads
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkDownloadDeletionTest {
    @Test fun deletingCompletedTaskRemovesMediaPartFileAndItsOwnFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("network-player-downloads", Context.MODE_PRIVATE)
        val previous = prefs.getString("tasks", null)
        val id = UUID.randomUUID().toString()
        val root = File(context.cacheDir, "network-delete-test-${UUID.randomUUID()}")
        val folder = File(root, id).apply { check(mkdirs()) }
        val video = File(folder, "episode.mp4").apply { writeBytes(ByteArray(64)) }
        File(folder, "episode.mp4.part").writeBytes(ByteArray(8))
        File(folder, "stale.tmp").writeBytes(ByteArray(8))
        val task = JSONObject()
            .put("id", id).put("title", "episode").put("url", "https://example.invalid/episode.mp4")
            .put("path", video.absolutePath).put("site", "fixture").put("created", System.currentTimeMillis())
            .put("bytes", 64).put("total", 64).put("speed", 0).put("status", "completed")
            .put("rootPath", root.absolutePath)
        prefs.edit().putString("tasks", JSONArray(previous ?: "[]").put(task).toString()).commit()
        try {
            NetworkDownloads.delete(context, id, removeFile = true)
            val deadline = SystemClock.elapsedRealtime() + 10_000L
            while (SystemClock.elapsedRealtime() < deadline && (folder.exists() || NetworkDownloads.list(context).any { it.id == id })) {
                SystemClock.sleep(50)
            }
            assertFalse("Media and partial file must be removed with the task folder", folder.exists())
            assertTrue("Task record must disappear only after disk deletion", NetworkDownloads.list(context).none { it.id == id })
        } finally {
            val editor = prefs.edit()
            if (previous == null) editor.remove("tasks") else editor.putString("tasks", previous)
            editor.commit()
            root.deleteRecursively()
        }
    }
}
