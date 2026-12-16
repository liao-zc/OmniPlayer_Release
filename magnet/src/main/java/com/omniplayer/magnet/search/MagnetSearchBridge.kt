package com.omniplayer.magnet

import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject
class MagnetSearchBridge(
    private val onResource: (String, JSONObject) -> Unit = { _, _ -> },
    private val onPagination: (String, JSONObject) -> Unit = { _, _ -> },
    private val onPage: (String, String, String, Int, Int, Int) -> Unit = { _, _, _, _, _, _ -> },
    private val onMagnet: (String, String, String, Boolean, Int) -> Unit,
    private val onSearchSubmittedCallback: (String) -> Unit = {}
) {
    @JavascriptInterface
    fun onSearchSubmitted(pageUrl: String) {
        runCatching { onSearchSubmittedCallback(pageUrl) }
    }

    @JavascriptInterface
    fun onPageInfoFrom(pageUrl: String, json: String) {
        runCatching { val value = JSONObject(json); onPagination(pageUrl, value); onPage(pageUrl, value.optString("url"), value.optString("next"), value.optInt("pending"), value.optInt("failures"), value.optInt("page")) }
    }
    @JavascriptInterface
    fun onResultsFrom(pageUrl: String, json: String) {
        runCatching {
            val rows = JSONArray(json)
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val link = normalizeP2pResourceUri(row.optString("source"))
                if (link != null) {
                    onMagnet(pageUrl, row.optString("title"), link, row.optBoolean("sourceMatched"), row.optInt("page")); onResource(pageUrl, row)
                }
            }
        }
    }
}
