package com.omniplayer

import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.magnet.MagnetHomeActivity
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Live acceptance for the published CiliDuo route, including its search frame. */
@RunWith(AndroidJUnit4::class)
class RealCiliduoSearchTest {
    @Test fun publishedRouteReturnsRealMagnetResults() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(
            "Live site access is required",
            InstrumentationRegistry.getArguments().getString("realCiliduoAcceptance") == "true"
        )
        val context = instrumentation.targetContext
        val stateFile = File(context.filesDir, "search-check.json")
        stateFile.delete()
        val scenario = ActivityScenario.launch<MagnetHomeActivity>(
            Intent(context, MagnetHomeActivity::class.java)
                .putExtra("test-engine", "磁力狗")
                .putExtra("test-query", "SW 中文")
        )
        try {
            val deadline = SystemClock.elapsedRealtime() + 100_000L
            var state = JSONObject()
            while (SystemClock.elapsedRealtime() < deadline) {
                state = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                if (state.optBoolean("complete")) break
                SystemClock.sleep(1_000L)
            }
            val results = state.optJSONArray("results")
            val diagnostics = listOf("search-scan.json", "search-web-error.json").associateWith { name ->
                runCatching { File(context.filesDir, name).readText().take(4000) }.getOrDefault("missing")
            }
            assertTrue("CiliDuo search did not complete: $state; diagnostics=$diagnostics", state.optBoolean("complete"))
            assertTrue("CiliDuo returned no magnet results: $state; diagnostics=$diagnostics", results != null && (0 until results.length()).any { index ->
                val row = results.optJSONObject(index)
                row != null && row.optString("title").isNotBlank() &&
                    row.optString("magnet").startsWith("magnet:?xt=urn:btih:", ignoreCase = true)
            })
        } finally {
            scenario.close()
        }
    }
}
