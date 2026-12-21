package com.omniplayer.magnet.protocol.ed2k

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import com.omniplayer.core.ui.OmniPageHeader
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniplayer.core.AppTheme
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.magnet.PlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private data class Ed2kSearchResult(
    val name: String,
    val size: Long,
    val sources: Int,
    val completeSources: Int,
    val link: String
)

class Ed2kSearchActivity : ComponentActivity() {
    private var beginSearchOnCreate = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        beginSearchOnCreate = savedInstanceState?.getBoolean(STATE_SEARCH_STARTED) != true
        TorrentTasks.initialize(applicationContext)
        val query = intent.getStringExtra(EXTRA_QUERY).orEmpty().trim()
        val automatic = intent.getBooleanExtra(EXTRA_AUTOMATIC, false)
        setContent {
            AppTheme {
                var state by remember { mutableStateOf(if (beginSearchOnCreate) "正在连接电驴网络…" else "正在更新搜索结果…") }
                var error by remember { mutableStateOf("") }
                var results by remember { mutableStateOf(emptyList<Ed2kSearchResult>()) }
                var automaticResultOpened by remember { mutableStateOf(false) }
                LaunchedEffect(query) {
                    val searchStartedAt = SystemClock.elapsedRealtime()
                    writeSearchDiagnostic(query, automatic, state, error, results, automaticResultOpened)
                    if (query.isBlank()) {
                        error = "没有可用于搜索的名称"
                        return@LaunchedEffect
                    }
                    if (beginSearchOnCreate) {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                Ed2kDownloadBackend.initialize(applicationContext)
                                Ed2kTransferEngine.startSearch(query)
                            }
                        }
                            .onFailure { error = it.message.orEmpty() }
                        beginSearchOnCreate = false
                    }
                    while (error.isBlank()) {
                        runCatching {
                            withContext(Dispatchers.IO) { Ed2kTransferEngine.searchResults() }
                        }.onSuccess { json ->
                            val snapshot = JSONObject(json)
                            state = snapshot.optString("state", "RUNNING")
                            val rows = snapshot.optJSONArray("results")
                            val updatedResults = buildList {
                                for (index in 0 until (rows?.length() ?: 0)) {
                                    val row = rows?.optJSONObject(index) ?: continue
                                    val link = row.optString("link")
                                    if (link.startsWith("ed2k://", true)) add(
                                        Ed2kSearchResult(
                                            name = row.optString("name"),
                                            size = row.optLong("size"),
                                            sources = row.optInt("sources"),
                                            completeSources = row.optInt("completeSources"),
                                            link = link
                                        )
                                    )
                                }
                            }
                            results = updatedResults
                            error = snapshot.optString("error")
                            if (automatic && !automaticResultOpened) {
                                val match = Ed2kFallbackMatchPolicy.bestMatch(query, updatedResults.map {
                                    Ed2kFallbackMatchPolicy.Candidate(it.name, it.link, it.sources, it.completeSources)
                                })
                                if (match != null) {
                                    automaticResultOpened = true
                                    writeSearchDiagnostic(query, automatic, state, error, updatedResults, true)
                                    openResult(updatedResults.first { it.link == match.candidate.link })
                                    return@LaunchedEffect
                                }
                                if (state != "RUNNING" && updatedResults.isNotEmpty()) {
                                    error = "找到结果，但没有名称和来源均可靠匹配的电驴文件"
                                }
                            }
                            writeSearchDiagnostic(query, automatic, state, error, updatedResults, automaticResultOpened)
                        }.onFailure { error = it.message.orEmpty() }
                        if (state == "RUNNING" && SystemClock.elapsedRealtime() - searchStartedAt >= SEARCH_TIMEOUT_MS) {
                            error = "搜索超时，当前网络没有返回可用结果。"
                            runCatching { withContext(Dispatchers.IO) { Ed2kTransferEngine.stopSearch() } }
                            writeSearchDiagnostic(query, automatic, state, error, results, automaticResultOpened)
                            break
                        }
                        if (state != "RUNNING" || error.isNotBlank()) break
                        delay(1_000)
                    }
                }
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OmniPageHeader(
                        title = "电驴网络搜索",
                        onBack = { finish() },
                        actions = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.padding(horizontal = 16.dp)) }
                    )
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Text(query, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        when {
                            error.isNotBlank() -> error
                            state == "RUNNING" -> "正在查询 eMule 服务端和 Kad；可以先选择已返回的结果。"
                            results.isEmpty() -> "搜索完成，没有找到可用文件。"
                            else -> "搜索完成，共找到 ${results.size} 个资源。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(results, key = { it.link }) { result ->
                            Card(
                                Modifier.fillMaxWidth().clickable { openResult(result) },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(result.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${formatBytes(result.size)} · ${result.sources} 个来源 · ${result.completeSources} 个完整来源",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Text("选择后使用电驴下载，并在磁力播放器中播放", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_SEARCH_STARTED, !beginSearchOnCreate)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) {
            runCatching { Ed2kTransferEngine.stopSearch() }
        }
        super.onDestroy()
    }

    private fun openResult(result: Ed2kSearchResult) {
        startActivity(
            Intent(this, PlayerActivity::class.java)
                .putExtra("source", result.link)
                .putExtra("title", result.name)
                .putExtra("mode", "play")
        )
        finish()
    }

    private fun writeSearchDiagnostic(
        query: String,
        automatic: Boolean,
        state: String,
        error: String,
        results: List<Ed2kSearchResult>,
        automaticResultOpened: Boolean
    ) {
        runCatching {
            val bestMatch = Ed2kFallbackMatchPolicy.bestMatch(query, results.map {
                Ed2kFallbackMatchPolicy.Candidate(it.name, it.link, it.sources, it.completeSources)
            })
            val value = JSONObject()
                .put("query", query)
                .put("automatic", automatic)
                .put("state", state)
                .put("error", error)
                .put("resultCount", results.size)
                .put("bestMatch", bestMatch?.candidate?.name.orEmpty())
                .put("bestMatchConfidence", bestMatch?.confidence ?: 0.0)
                .put("automaticResultOpened", automaticResultOpened)
                .put("network", runCatching { JSONObject(Ed2kTransferEngine.networkStatus()) }.getOrDefault(JSONObject()))
            File(filesDir, "ed2k-search-check.json").writeText(value.toString())
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1_000L) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        do {
            value /= 1_000.0
            unit++
        } while (value >= 1_000.0 && unit < units.lastIndex)
        return "%.2f %s".format(value, units[unit])
    }

    companion object {
        private const val EXTRA_QUERY = "ed2k-search-query"
        private const val EXTRA_AUTOMATIC = "ed2k-search-automatic"
        private const val STATE_SEARCH_STARTED = "ed2k-search-started"
        private const val SEARCH_TIMEOUT_MS = 60_000L

        fun intent(context: android.content.Context, query: String, automatic: Boolean = false) =
            Intent(context, Ed2kSearchActivity::class.java)
                .putExtra(EXTRA_QUERY, query)
                .putExtra(EXTRA_AUTOMATIC, automatic)
    }
}
