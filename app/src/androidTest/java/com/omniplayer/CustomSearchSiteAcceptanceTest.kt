package com.omniplayer

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.SettingsStore
import com.omniplayer.magnet.SearchEngineStore
import com.omniplayer.magnet.MagnetHomeActivity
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
        // Older live-site acceptance runs may leave a process-wide HTTP selector behind.
        // The app accepts an explicit proxy only for this debuggable acceptance activity.
        java.net.ProxySelector.setDefault(null)
        val context = instrumentation.targetContext
        val prefs = SettingsStore.prefs(context)
        val original = SearchEngineStore.load(context)
        val originalSelection = prefs.getString("search-name", SearchEngineStore.defaultName(context))
        val requestedSite = InstrumentationRegistry.getArguments().getString("customSearchSite")
        val proxyPort = InstrumentationRegistry.getArguments().getString("customSearchProxyPort")?.toIntOrNull() ?: 0
        val cases = listOf(
            "磁力狗" to "https://clg.im/",
            "磁力多" to "https://am.cilido.top/",
            "磁力库" to "https://0mag.biz/",
            "磁力宝" to "https://cilibao.top/",
            "磁力狐" to "https://btfox.xyz/"
        ).filter { requestedSite.isNullOrBlank() || it.first == requestedSite }
        assertTrue("Unknown custom site filter: $requestedSite", cases.isNotEmpty())
        val reports = mutableListOf<JSONObject>()
        try {
            for ((name, url) in cases) {
                val current = SearchEngineStore.load(context)
                val retained = current.filterNot { it.name == name || it.homepage == url }.take(9)
                SearchEngineStore.save(context, retained + SearchProvider(name, url), name)
                val stateFile = File(context.filesDir, "search-check.json")
                val scanFile = File(context.filesDir, "search-scan.json")
                val webErrorFile = File(context.filesDir, "search-web-error.json")
                stateFile.delete()
                scanFile.delete()
                webErrorFile.delete()
                val scenario = ActivityScenario.launch<MagnetHomeActivity>(
                    Intent(context, MagnetHomeActivity::class.java)
                        .putExtra("test-engine", name)
                        .putExtra("test-webview-proxy-port", proxyPort)
                        .putExtra("test-query", "SW 中文")
                )
                try {
                    val deadline = SystemClock.elapsedRealtime() + 180_000L
                    var state = JSONObject()
                    var scanner = JSONObject()
                    while (SystemClock.elapsedRealtime() < deadline) {
                        state = runCatching { JSONObject(stateFile.readText()) }.getOrDefault(JSONObject())
                        scanner = runCatching { JSONObject(scanFile.readText()) }.getOrDefault(JSONObject())
                        val magnetCount = state.optJSONArray("results")?.length() ?: 0
                        val pageHost = android.net.Uri.parse(state.optString("webUrl")).host.orEmpty()
                        val scannerHost = android.net.Uri.parse(scanner.optString("url")).host.orEmpty()
                        val scannerSettled = pageHost.isNotBlank() && pageHost.equals(scannerHost, ignoreCase = true) &&
                            !scanner.optBoolean("running") && scanner.optInt("completedLinks") >= scanner.optInt("visited")
                        val automaticRetrySettled = magnetCount > 0 || state.optInt("automaticRetries") > 0
                        if ((state.optBoolean("complete") && automaticRetrySettled) || (magnetCount > 0 && scannerSettled)) break
                        SystemClock.sleep(500L)
                    }
                    val webError = runCatching { JSONObject(webErrorFile.readText()) }.getOrDefault(JSONObject())
                    val case = JSONObject().put("site", url).put("state", state).put("scanner", scanner)
                        .put("webError", webError)
                    if (state.optString("next").isNotBlank() && (state.optJSONArray("results")?.length() ?: 0) > 0) {
                        assertTrue("${name} exposed next page but not its page count: $state", state.optInt("totalPages") > state.optInt("page"))
                    }
                    val landedHost = android.net.Uri.parse(state.optString("webUrl")).host.orEmpty()
                    val configuredProvider = SearchEngineStore.load(context).first { it.homepage == url }
                    val routeMatched = SearchEngineStore.profile(context, configuredProvider)?.matchesHost(landedHost) == true
                    val rows = state.optJSONArray("results") ?: JSONArray()
                    val metadata = JSONObject()
                        .put("titles", (0 until rows.length()).count { index -> rows.optJSONObject(index)?.optString("title").orEmpty().let { title -> title.isNotBlank() && !title.startsWith("未提供文件名") && title != "磁力资源" } })
                        .put("sizes", (0 until rows.length()).count { index -> rows.optJSONObject(index)?.let { row -> row.optLong("bytes") > 0L || row.optString("sizeText").isNotBlank() } == true })
                        .put("heat", (0 until rows.length()).count { index -> rows.optJSONObject(index)?.optString("heat").orEmpty().isNotBlank() })
                        .put("dates", (0 until rows.length()).count { index -> rows.optJSONObject(index)?.optString("publishedAt").orEmpty().isNotBlank() })
                        .put("formats", (0 until rows.length()).count { index -> rows.optJSONObject(index)?.optString("format").orEmpty().isNotBlank() })
                    case.put("metadata", metadata)
                    val requiredMetadata = when (name) {
                        "磁力狗" -> listOf("heat", "dates", "formats")
                        "磁力多" -> listOf("dates")
                        "磁力库" -> listOf("formats")
                        "磁力宝" -> listOf("heat", "dates")
                        "磁力狐" -> listOf("dates", "formats")
                        else -> emptyList()
                    }
                    val magnets = rows.length()
                    val failures = buildList {
                        if (magnets == 0) add("no magnet results")
                        if (magnets > 0 && metadata.optInt("titles") == 0) add("no filenames")
                        if (magnets > 0 && metadata.optInt("sizes") == 0) add("no file sizes")
                        if (!routeMatched && landedHost.isNotBlank() && !landedHost.equals(android.net.Uri.parse(url).host, true)) add("route host was not learned: $landedHost")
                        requiredMetadata.filter { metadata.optInt(it) == 0 }.forEach { add("no browser-visible $it metadata") }
                    }
                    case.put("routeMatched", routeMatched).put("validationFailures", JSONArray(failures))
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
        java.net.ProxySelector.setDefault(null)
        val report = JSONObject().put("cases", reports)
        File(context.filesDir, "custom-search-acceptance.json").writeText(report.toString(2))
        val summary = JSONArray()
        reports.forEach { item ->
            val state = item.optJSONObject("state") ?: JSONObject()
            val scanner = item.optJSONObject("scanner") ?: JSONObject()
            val summaryRows = state.optJSONArray("results") ?: JSONArray()
            val first = summaryRows.optJSONObject(0) ?: JSONObject()
            summary.put(JSONObject().put("site", item.optString("site"))
                .put("state", state.optString("state")).put("page", state.optInt("page"))
                .put("landedUrl", state.optString("webUrl"))
                .put("magnetCount", state.optJSONArray("results")?.length() ?: 0)
                .put("firstTitle", first.optString("title")).put("firstMagnet", first.optString("magnet"))
                .put("metadata", item.optJSONObject("metadata") ?: JSONObject())
                .put("validationFailures", item.optJSONArray("validationFailures") ?: JSONArray())
                .put("next", state.optString("next")).put("scanner", JSONObject()
                    .put("visited", scanner.optInt("visited")).put("completedLinks", scanner.optInt("completedLinks"))
                    .put("emitted", scanner.optInt("emitted")).put("running", scanner.optBoolean("running"))))
        }
        Log.i("CustomSearchAcceptance", summary.toString())
        val invalid = reports.filter { (it.optJSONArray("validationFailures")?.length() ?: 0) > 0 }
        assertTrue("One or more sites failed result/metadata acceptance: $summary; diagnostics=$report", reports.size == cases.size && invalid.isEmpty())
    }

}
