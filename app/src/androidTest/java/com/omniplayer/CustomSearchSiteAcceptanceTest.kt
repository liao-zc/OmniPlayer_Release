package com.omniplayer

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.SettingsStore
import com.omniplayer.magnet.SearchEngineStore
import com.omniplayer.magnet.SearchProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Opt-in live acceptance for user-added search providers. */
@RunWith(AndroidJUnit4::class)
class CustomSearchSiteAcceptanceTest {
    @Test fun customSitesSubmitSearchAndReturnMagnets() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(
            "Live custom-site acceptance is opt-in",
            InstrumentationRegistry.getArguments().getString("customSearchAcceptance") == "true"
        )
        val context = instrumentation.targetContext
        val prefs = SettingsStore.prefs(context)
        val original = SearchEngineStore.load(context)
        val originalSelection = prefs.getString("search-name", SearchEngineStore.defaultName(context))
        val requestedSite = InstrumentationRegistry.getArguments().getString("customSearchSite")
        val cases = listOf(
            "0mag" to "https://0mag.biz/",
            "cilibao" to "https://cilibao.top/",
            "btfox" to "https://btfox.xyz/"
        ).filter { requestedSite.isNullOrBlank() || it.first == requestedSite }
        assertTrue("Unknown custom site filter: $requestedSite", cases.isNotEmpty())
        val reports = mutableListOf<JSONObject>()
        try {
            for ((name, url) in cases) {
                val current = SearchEngineStore.load(context)
                val retained = current.filterNot { it.name == name || it.homepage == url }.take(9)
                SearchEngineStore.save(context, retained + SearchProvider(name, url), name)
                val stateFile = File(context.filesDir, "search-check.json")
                stateFile.delete()
                val scenario = ActivityScenario.launch<MainActivity>(
                    Intent(context, MainActivity::class.java)
                        .putExtra("test-engine", name)
                        .putExtra("test-query", "ubuntu")
                )
                try {
                    val deadline = SystemClock.elapsedRealtime() + 180_000L
                    var state = JSONObject()
                    while (SystemClock.elapsedRealtime() < deadline) {
                        state = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                        if (state.optBoolean("complete")) break
                        SystemClock.sleep(500L)
                    }
                    val scanner = runCatching { JSONObject(File(context.filesDir, "search-scan.json").readText()) }
                        .getOrDefault(JSONObject())
                    val case = JSONObject().put("site", url).put("state", state).put("scanner", scanner)
                    if (state.optString("next").isNotBlank() && (state.optJSONArray("results")?.length() ?: 0) > 0) {
                        assertTrue("${name} exposed next page but not its page count: $state", state.optInt("totalPages") > state.optInt("page"))
                    }
                    reports += case
                } finally {
                    scenario.close()
                }
            }
        } finally {
            val restoreName = originalSelection?.takeIf { name -> original.any { it.name == name } }
                ?: original.first().name
            SearchEngineStore.save(context, original, restoreName)
        }
        val report = JSONObject().put("cases", reports)
        File(context.filesDir, "custom-search-acceptance.json").writeText(report.toString(2))
        val summary = JSONArray()
        reports.forEach { item ->
            val state = item.optJSONObject("state") ?: JSONObject()
            val scanner = item.optJSONObject("scanner") ?: JSONObject()
            val first = state.optJSONArray("results")?.optJSONObject(0) ?: JSONObject()
            summary.put(JSONObject().put("site", item.optString("site"))
                .put("state", state.optString("state")).put("page", state.optInt("page"))
                .put("magnetCount", state.optJSONArray("results")?.length() ?: 0)
                .put("firstTitle", first.optString("title")).put("firstMagnet", first.optString("magnet"))
                .put("next", state.optString("next")).put("scanner", JSONObject()
                    .put("visited", scanner.optInt("visited")).put("completedLinks", scanner.optInt("completedLinks"))
                    .put("emitted", scanner.optInt("emitted")).put("running", scanner.optBoolean("running"))))
        }
        Log.i("CustomSearchAcceptance", summary.toString())
        val misses = reports.filter { (it.optJSONObject("state")?.optJSONArray("results")?.length() ?: 0) == 0 }
        assertTrue("Sites did not return real magnets: $report", reports.size == cases.size && misses.isEmpty())
    }

}
