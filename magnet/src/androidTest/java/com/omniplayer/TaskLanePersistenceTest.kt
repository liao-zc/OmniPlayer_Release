package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.HistoryStore
import com.omniplayer.magnet.MagnetSettingsStore
import com.omniplayer.magnet.MagnetStoragePaths
import com.omniplayer.magnet.LibraryStore
import com.omniplayer.magnet.StoredVideos
import com.omniplayer.magnet.TaskLanePolicy
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TaskLanePersistenceTest {
    @Test fun playbackPositionIsStoredAndRestoredPerTorrentFile() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val hash = "fedcba9876543210fedcba9876543210fedcba98"
            val source = "magnet:?xt=urn:btih:$hash&dn=episode.mkv&so=2"
            try {
                LibraryStore.addPlayback(context, "episode.mkv", source, 481_000, 1_200_000)
                assertEquals(481_000L, LibraryStore.playbackPosition(context, hash, 2))
                assertEquals(0L, LibraryStore.playbackPosition(context, hash, 1))
            } finally {
                LibraryStore.removeEntries(context, "播放", setOf(source))
                HistoryStore.remove(context, "播放", source)
            }
        }

    @Test fun taskFoldersUseOmniPlayerNameAndMigrateLegacyData() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val root = File(context.cacheDir, "task-folder-migration-check").apply { deleteRecursively(); mkdirs() }
            val prefs = MagnetSettingsStore.prefs(context)
            val previous = prefs.getString("download-path", null)
            prefs.edit().putString("download-path", root.absolutePath).commit()
            try {
                val id = "migration-check"
                val legacy = File(root, "FreeMangnetPlayerTasks/$id").apply { mkdirs() }
                File(legacy, "resume.dat").writeText("keep")
                val migrated = MagnetStoragePaths.taskFolder(context, true, id)
                assertEquals("OmniPlayerTasks", migrated.parentFile?.name)
                assertTrue(File(migrated, "resume.dat").readText() == "keep")
                assertTrue(!legacy.exists())
            } finally {
                prefs.edit().putString("download-path", previous).commit()
                root.deleteRecursively()
            }
        }

    @Test fun confirmedNoDataWarningPersistsAndDoesNotConsumeDownloadSlots() {
            assertEquals(false, TaskLanePolicy.shouldWarnUnplayable(false, true, false, 0, 0, 600_000))
            assertEquals(false, TaskLanePolicy.shouldWarnUnplayable(true, true, true, 0, 0, 600_000))
            assertEquals(false, TaskLanePolicy.shouldWarnUnplayable(true, true, false, 1, 0, 600_000))
            assertEquals(false, TaskLanePolicy.shouldWarnUnplayable(true, true, false, 0, 1, 600_000))
            assertEquals(false, TaskLanePolicy.shouldWarnUnplayable(true, true, false, 0, 0, TaskLanePolicy.NO_DATA_WARNING_AFTER_MS - 1))
            assertEquals(true, TaskLanePolicy.shouldWarnUnplayable(true, true, false, 0, 0, TaskLanePolicy.NO_DATA_WARNING_AFTER_MS))

            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val id = "abcdef0123456789abcdef0123456789abcdef01"
            val source = "magnet:?xt=urn:btih:$id"
            val failed = TorrentTask(id, source, "No seed", File(context.cacheDir, id), true).apply {
                files = listOf(TaskFile(0, "episode.mkv", 1024))
                selected = setOf(0)
                job = Job()
            }
            val reason = "⚠ 无法播放：没有收到有效视频数据"
            TorrentTasks.tasks[id] = failed
            try {
                LibraryStore.addFavorite(context, "No seed", source)
                LibraryStore.addPlayback(context, "No seed", source)
                LibraryStore.updateDownload(context, "No seed", source, reason)
                LibraryStore.markUnplayable(context, failed, reason)

                assertEquals(reason, LibraryStore.readFavorites(context).first { it.source == source }.unplayableReason)
                assertEquals(reason, LibraryStore.readPlaybacks(context).first { it.source == source }.unplayableReason)
                assertEquals(reason, LibraryStore.readDownloads(context).first { it.source.contains(id) }.unplayableReason)
                assertEquals(0, TaskLanePolicy.activeCount(listOf(failed), true))
                failed.download = false; failed.retainedCache = true; failed.paused = false
                assertEquals(0, TaskLanePolicy.activeCount(listOf(failed), false))
            } finally {
                failed.job?.cancel()
                TorrentTasks.tasks.remove(id)
                LibraryStore.removeEntries(context, "收藏", setOf(source))
                LibraryStore.removeEntries(context, "播放", setOf(source))
                LibraryStore.removeEntries(context, "下载", setOf(source, StoredVideos.fileSource(failed, failed.files.first())))
                LibraryStore.removeEntries(context, "缓存", setOf(source))
            }
        }
}
