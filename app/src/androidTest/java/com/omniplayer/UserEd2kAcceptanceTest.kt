package com.omniplayer

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.magnet.protocol.ed2k.Ed2kSearchActivity
import com.omniplayer.magnet.protocol.ed2k.Ed2kTransferEngine
import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UserEd2kAcceptanceTest {
    @Test fun stalledEd2kSearchShowsTimeoutInsteadOfRunningForever() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("eD2K search timeout acceptance is opt-in", args.getString("ed2kSearchTimeoutAcceptance") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        TorrentTasks.initialize(context)
        val bootstrapDeadline = System.currentTimeMillis() + 30_000L
        while (System.currentTimeMillis() < bootstrapDeadline) {
            val network = runCatching { JSONObject(Ed2kTransferEngine.networkStatus()).optJSONObject("dht") }
                .getOrNull()
            if ((network?.optInt("LiveNodes") ?: 0) >= 5) break
            Thread.sleep(500L)
        }
        val query = "timeout-${UUID.randomUUID()}"
        val stateFile = File(context.filesDir, "ed2k-search-check.json")
        val scenario = ActivityScenario.launch<Ed2kSearchActivity>(
            Ed2kSearchActivity.intent(context, query, automatic = true)
        )
        var diagnostic = JSONObject()
        val deadline = System.currentTimeMillis() + 120_000L
        try {
            while (System.currentTimeMillis() < deadline) {
                diagnostic = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                if (diagnostic.optString("error").contains("搜索超时")) break
                Thread.sleep(500L)
            }
            assertTrue("stalled eD2K search did not time out: $diagnostic",
                diagnostic.optString("error").contains("搜索超时"))
        } finally {
            scenario.close()
        }
    }

    @Test fun suppliedEd2kRendersWhileFileIsStillDownloading() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Real eD2K playback acceptance is opt-in", args.getString("realEd2kAcceptance") == "true")
        val source = args.getString("source").orEmpty().ifBlank {
            runCatching { String(android.util.Base64.decode(args.getString("sourceBase64").orEmpty(), android.util.Base64.DEFAULT)) }
                .getOrDefault("")
        }
        assertTrue("acceptance source must be an eD2K file link", source.startsWith("ed2k://|file|", true))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stateFile = File(context.filesDir, "torrent-check.json")
        val timeoutMs = args.getString("timeoutMs")?.toLongOrNull()?.coerceIn(60_000L, 30 * 60_000L) ?: 15 * 60_000L
        val scenario = ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java)
            .putExtra("source", source).putExtra("title", "eD2K acceptance").putExtra("mode", "play"))
        var last = JSONObject()
        var advanced = false
        var initialPosition = -1L
        val deadline = System.currentTimeMillis() + timeoutMs
        try {
            while (System.currentTimeMillis() < deadline) {
                last = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                if (last.optLong("renderedFrameAt") > 0 && last.optInt("videoHeight") > 0 && last.optLong("duration") > 0) {
                    val position = last.optLong("position")
                    if (initialPosition < 0) initialPosition = position
                    if (position - initialPosition >= 15_000L) {
                        advanced = true
                        break
                    }
                }
                Thread.sleep(1_000L)
            }
            last.put("eD2kPlaybackAdvanced", advanced)
            last.put("ed2kNetworkSnapshot", runCatching {
                JSONObject(last.optString("ed2kNetwork"))
            }.getOrDefault(JSONObject()))
            runCatching { stateFile.writeText(last.toString()) }
            assertTrue("eD2K did not produce a video frame and 15 seconds of playback: $last", advanced)
            assertTrue("eD2K playback must begin before the full file is downloaded: $last",
                last.optLong("downloaded") in 0 until last.optLong("total"))
        } finally {
            Ed2kLink.parse(source)?.let { link -> TorrentTasks.tasks[link.hash]?.let { runCatching { TorrentTasks.pause(it) } } }
            scenario.close()
        }
    }
}
