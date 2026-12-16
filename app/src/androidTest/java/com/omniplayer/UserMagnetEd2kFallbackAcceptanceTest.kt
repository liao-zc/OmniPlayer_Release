package com.omniplayer

import android.content.Intent
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.PlayerActivity
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class UserMagnetEd2kFallbackAcceptanceTest {
    @Test fun zeroProgressMagnetAutomaticallyFallsBackToPlayableEd2kSource() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Real BT to eD2K fallback acceptance is opt-in", args.getString("realEd2kFallbackAcceptance") == "true")
        val hash = args.getString("hash").orEmpty().lowercase()
        assertTrue("acceptance BTIH must be 40 hexadecimal characters", hash.matches(Regex("[a-f0-9]{40}")))
        val name = args.getString("displayName").orEmpty().ifBlank {
            runCatching {
                String(android.util.Base64.decode(args.getString("displayNameBase64").orEmpty(), android.util.Base64.DEFAULT))
            }.getOrDefault("")
        }
        assertTrue("acceptance search name is required", name.length >= 5)
        val magnet = "magnet:?xt=urn:btih:$hash&dn=" + android.net.Uri.encode(name)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stateFile = File(context.filesDir, "torrent-check.json")
        val timeoutMs = args.getString("timeoutMs")?.toLongOrNull()?.coerceIn(240_000L, 20 * 60_000L) ?: 10 * 60_000L
        val scenario = ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java)
            .putExtra("source", magnet).putExtra("title", name).putExtra("mode", "play"))
        var last = JSONObject()
        var fallbackSeen = false
        var advanced = false
        var playbackStart = -1L
        val deadline = System.currentTimeMillis() + timeoutMs
        try {
            while (System.currentTimeMillis() < deadline) {
                last = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                val search = runCatching {
                    JSONObject(File(context.filesDir, "ed2k-search-check.json").readText())
                }.getOrDefault(JSONObject())
                fallbackSeen = fallbackSeen || last.optString("source").startsWith("ed2k://", true) || search.optBoolean("automatic")
                if (fallbackSeen && (search.optString("state") != "RUNNING" || search.optString("error").isNotBlank())) break
                if (fallbackSeen && last.optString("source").startsWith("ed2k://", true) &&
                    last.optLong("renderedFrameAt") > 0 && last.optInt("videoHeight") > 0 && last.optLong("duration") > 0) {
                    val position = last.optLong("position")
                    if (playbackStart < 0) playbackStart = position
                    if (position - playbackStart >= 15_000L) {
                        advanced = true
                        break
                    }
                }
                Thread.sleep(1_000L)
            }
            val summary = JSONObject()
                .put("requestedBtih", hash)
                .put("searchName", name)
                .put("ed2kFallbackSeen", fallbackSeen)
                .put("ed2kSearch", runCatching { JSONObject(File(context.filesDir, "ed2k-search-check.json").readText()) }.getOrDefault(JSONObject()))
                .put("ed2kBootstrap", last.optString("ed2kBootstrap"))
                .put("ed2kNetwork", runCatching { JSONObject(last.optString("ed2kNetwork")) }.getOrDefault(JSONObject()))
                .put("renderedFrameAt", last.optLong("renderedFrameAt"))
                .put("videoHeight", last.optInt("videoHeight"))
                .put("duration", last.optLong("duration"))
                .put("position", last.optLong("position"))
                .put("downloaded", last.optLong("downloaded"))
                .put("total", last.optLong("total"))
                .put("peers", last.optInt("peers"))
                .put("rate", last.optInt("rate"))
                .put("playerError", last.optString("playerError"))
            Log.i("MagnetEd2kFallback", summary.toString())
            assertTrue("BT did not automatically start an eD2K search: $summary", fallbackSeen)
            assertTrue("eD2K search returned no matching playable result: $summary",
                last.optString("source").startsWith("ed2k://", true))
            assertTrue("eD2K fallback did not render and advance video: $summary", advanced)
            assertTrue("fallback must stream before complete download: $summary",
                last.optLong("downloaded") in 0 until last.optLong("total"))
        } finally {
            TorrentTasks.tasks[hash]?.let { runCatching { TorrentTasks.pause(it) } }
            TorrentTasks.tasks.values.filter { Ed2kLink.parse(it.source) != null && it.title == name }
                .forEach { runCatching { TorrentTasks.pause(it) } }
            scenario.close()
        }
    }
}
