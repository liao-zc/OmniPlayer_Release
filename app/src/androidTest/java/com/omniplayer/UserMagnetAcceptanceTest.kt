package com.omniplayer

import android.content.Intent
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ActivityScenario
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.TorrentTasks
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class UserMagnetAcceptanceTest {
    @Test fun suppliedMagnetResolvesAndRendersVideo() {
        assumeTrue(
            "Real magnet playback acceptance is opt-in because it requires live peers for this exact hash",
            InstrumentationRegistry.getArguments().getString("realMagnetAcceptance") == "true"
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val requireFullPlayback = InstrumentationRegistry.getArguments().getString("requireFullPlayback") == "true"
        val requirePartialPlayback = InstrumentationRegistry.getArguments().getString("requirePartialPlayback") == "true"
        val hash = InstrumentationRegistry.getArguments().getString("hash", "2BBBEE8956892338B47F0284F0C16D0C513092A5").lowercase()
        assertTrue("acceptance BTIH must be 40 hexadecimal characters", hash.matches(Regex("[a-f0-9]{40}")))
        val explicitPeer = InstrumentationRegistry.getArguments().getString("peer").orEmpty()
        assertTrue("acceptance peer must be an IPv4 address and port", explicitPeer.isBlank() || explicitPeer.matches(Regex("[0-9.]+:[0-9]{1,5}")))
        val exactSource = InstrumentationRegistry.getArguments().getString("exactSource").orEmpty()
        val fallbackSource = InstrumentationRegistry.getArguments().getString("fallbackSource").orEmpty()
        val acceptableSource = InstrumentationRegistry.getArguments().getString("acceptableSource").orEmpty()
        val displayName = InstrumentationRegistry.getArguments().getString("displayName").orEmpty()
        val magnet = "magnet:?xt=urn:btih:$hash" +
            displayName.takeIf(String::isNotBlank)?.let { "&dn=" + android.net.Uri.encode(it) }.orEmpty() +
            explicitPeer.takeIf(String::isNotBlank)?.let { "&x.pe=$it" }.orEmpty() +
            listOf(exactSource, fallbackSource).filter(String::isNotBlank)
                .joinToString("") { "&xs=" + android.net.Uri.encode(it) } +
            acceptableSource.takeIf(String::isNotBlank)?.let { "&as=" + android.net.Uri.encode(it) }.orEmpty()
        val stateFile = File(context.filesDir, "torrent-check.json")
        val scenario = ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java)
            .putExtra("source", magnet).putExtra("title", "user magnet acceptance").putExtra("mode", "play"))
        var last = JSONObject()
        var metadataSeen = false
        var firstFrameAt = 0L
        var firstProgressAt = 0L
        var firstPosition = 0L
        var firstFrameDownloadedBytes = -1L
        var firstFrameFileSize = -1L
        // Slow but live public swarms can need well beyond 12 minutes to verify
        // every 8 MiB piece before the local full-playback portion can begin.
        val deadline = System.currentTimeMillis() + if (requireFullPlayback) 45 * 60_000L else 6 * 60_000L
        try {
            while (System.currentTimeMillis() < deadline) {
                last = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                if (last.optString("id").equals(hash, true) && last.optBoolean("metadata")) metadataSeen = true
                if (metadataSeen && last.optLong("renderedFrameAt") > 0L && last.optInt("videoHeight") > 0 && last.optLong("duration") > 0L) {
                    if (firstFrameAt == 0L) {
                        firstFrameAt = System.currentTimeMillis()
                        firstPosition = last.optLong("position")
                        val selectedIndex = last.optInt("currentFile", -1)
                        val rows = last.optJSONArray("files")
                        if (rows != null) for (index in 0 until rows.length()) {
                            val row = rows.optJSONObject(index) ?: continue
                            if (row.optInt("index", -2) == selectedIndex) {
                                firstFrameDownloadedBytes = row.optLong("done", -1L)
                                firstFrameFileSize = row.optLong("size", -1L)
                                break
                            }
                        }
                    }
                    val position = last.optLong("position")
                    val duration = last.optLong("duration")
                    if ((!requireFullPlayback && position - firstPosition >= 15_000L) ||
                        (requireFullPlayback && duration > 0L && position >= duration - 1_500L)) {
                        firstProgressAt = System.currentTimeMillis()
                        break
                    }
                }
                Thread.sleep(1_000L)
            }
            // Preserve a private, temporary copy so the cloud runner can probe
            // the selected bytes with FFmpeg. run-as cannot reliably read the
            // app-owned external-storage tree directly. The workflow deletes
            // this file after the probe and never uploads media bytes.
            val candidates = last.optJSONArray("localPlaybackCandidates")
            val candidatePath = (0 until (candidates?.length() ?: 0))
                .asSequence()
                .mapNotNull { candidates?.optJSONObject(it)?.optString("path")?.takeIf(String::isNotBlank) }
                .firstOrNull { (requireFullPlayback || firstFrameAt > 0L) && File(it).isFile }
            if (candidatePath != null) {
                runCatching {
                    val diagnostic = File(context.filesDir, "acceptance-candidate.avi")
                    File(candidatePath).inputStream().use { input -> diagnostic.outputStream().use { input.copyTo(it) } }
                    last.put("diagnosticFile", "files/${diagnostic.name}")
                }.onFailure { last.put("diagnosticCopyError", it.javaClass.simpleName + ": " + it.message.orEmpty()) }
            }
            runCatching { stateFile.writeText(last.toString()) }
            Log.i("UserMagnetAcceptance", "summary=" + JSONObject()
                .put("btih", hash).put("fullPlaybackRequested", requireFullPlayback)
                .put("firstFrameAt", last.optLong("renderedFrameAt"))
                .put("videoHeight", last.optInt("videoHeight"))
                .put("durationMs", last.optLong("duration"))
                .put("positionMs", last.optLong("position"))
                .put("playbackMs", last.optLong("playbackMilliseconds"))
                .put("rebufferCount", last.optInt("rebufferCount"))
                .put("downloadedBytes", last.optLong("downloaded"))
                .put("firstFrameDownloadedBytes", firstFrameDownloadedBytes)
                .put("firstFrameFileSize", firstFrameFileSize)
                .put("playerError", last.optString("playerError"))
                .put("playerDebug", last.optJSONObject("playerDebug") ?: JSONObject())
                .toString())
            Log.i("UserMagnetAcceptance", "state=" + last.toString())
            assertTrue("torrent metadata/file list was not resolved: $last", metadataSeen)
            val videoFiles = last.optJSONArray("files")
            assertTrue("resolved metadata has no video file: $last", videoFiles != null && (0 until videoFiles.length()).any { videoFiles.getJSONObject(it).optString("path").substringAfterLast('.').lowercase() in setOf("mp4", "mkv", "avi", "mov", "webm", "ts", "m4v", "wmv", "flv", "mpg", "mpeg", "3gp", "rmvb", "rm", "ogv", "m2ts", "divx") })
            assertTrue("no video frame was produced: $last", firstFrameAt > 0L)
            if (requirePartialPlayback) {
                assertTrue("first video frame arrived only after the selected file completed: $last",
                    firstFrameDownloadedBytes in 0 until firstFrameFileSize)
            }
            val playerDebug = last.optJSONObject("playerDebug") ?: JSONObject()
            if (playerDebug.optInt("vlcAudioTracks") > 0) {
                assertTrue("video has audio but the decoder disabled its audio track: $last",
                    playerDebug.optInt("vlcSelectedAudioTrack", -1) >= 0)
            }
            val selectedPath = videoFiles!!.let { rows -> (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                .firstOrNull { it.optInt("index", -2) == last.optInt("currentFile", -1) }?.optString("path").orEmpty() }
            if (!requireFullPlayback && selectedPath.substringAfterLast('.', "").lowercase() in setOf("avi", "divx")) {
                assertTrue("AVI must render its first frame before the selected file fully downloads: $last",
                    firstFrameDownloadedBytes in 0 until firstFrameFileSize)
            }
            if (requireFullPlayback) {
                val duration = last.optLong("duration")
                val position = last.optLong("position")
                assertTrue("video did not reach the end of its full duration: $last", firstProgressAt > 0L && duration > 0L && duration - position in 0L..1_500L)
                val bufferingTransitions = last.optJSONObject("playerDebug")?.optInt("vlcBufferingTransitions", 0) ?: 0
                assertTrue("full AVI playback repeatedly rebuffered ($bufferingTransitions transitions): $last", bufferingTransitions <= 3)
                last.put("fullPlaybackVerified", true)
            } else {
                assertTrue("video playback position did not advance 15 seconds: $last", firstProgressAt > 0L)
            }
        } finally {
            TorrentTasks.tasks[hash]?.let { runCatching { TorrentTasks.pause(it) } }
            scenario.close()
            // Activity teardown may write its last live snapshot while the
            // scenario closes; persist the diagnostic path after teardown.
            runCatching { stateFile.writeText(last.toString()) }
        }
    }
}
