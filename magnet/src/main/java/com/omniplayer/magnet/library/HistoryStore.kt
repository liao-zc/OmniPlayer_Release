package com.omniplayer.magnet
import com.omniplayer.core.*
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow

data class HistoryEntry(val title: String, val source: String, val time: Long,
    val status: String = "", val position: Long = 0, val duration: Long = 0, val done: Long = 0, val size: Long = 0)

object HistoryStore {
    val kinds = listOf("搜索", "播放", "下载")
    val sections = listOf("搜索", "播放", "任务")
    private fun key(kind: String) = "history-$kind"
    private fun normalizedKind(kind: String) = if (kind == "缓存" || kind == "任务") "下载" else kind
    private fun rawRead(c: Context, kind: String): List<HistoryEntry> = runCatching {
        val a=JSONArray(MagnetSettingsStore.prefs(c).getString(key(kind),"[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            HistoryEntry(it.getString("title"),it.getString("source"),it.getLong("time"),it.optString("status"),it.optLong("position"),it.optLong("duration"),it.optLong("done"),it.optLong("size"))
        }.sortedByDescending { it.time }
    }.getOrDefault(emptyList())
    @Synchronized fun read(c: Context, kind: String): List<HistoryEntry> {
        val normalized = normalizedKind(kind)
        if (normalized != "下载") return rawRead(c, normalized)
        val merged = (rawRead(c, "下载") + rawRead(c, "缓存"))
            .groupBy { it.source }
            .map { (_, rows) -> rows.maxBy { it.time } }
            .sortedByDescending { it.time }.take(50)
        if (rawRead(c, "缓存").isNotEmpty()) {
            rawWrite(c, "下载", merged)
            rawWrite(c, "缓存", emptyList())
        }
        return merged
    }
    private fun rawWrite(c: Context, kind: String, rows: List<HistoryEntry>) {
        val a=JSONArray();rows.forEach { a.put(JSONObject().put("title",it.title).put("source",it.source).put("time",it.time).put("status",it.status).put("position",it.position).put("duration",it.duration).put("done",it.done).put("size",it.size)) }
        MagnetSettingsStore.prefs(c).edit().putString(key(kind),a.toString()).apply()
    }
    private fun write(c: Context, kind: String, rows: List<HistoryEntry>) = rawWrite(c, normalizedKind(kind), rows)
    @Synchronized fun record(c: Context, kind: String, entry: HistoryEntry) {
        val normalized = normalizedKind(kind)
        val limit=when(normalized) { "搜索" -> 50; "播放" -> 100; else -> 50 }
        write(c,normalized,(listOf(entry)+read(c,normalized).filter { it.source!=entry.source }).sortedByDescending { it.time }.take(limit))
    }
    @Synchronized fun update(c: Context, kind: String, entry: HistoryEntry) {
        val normalized = normalizedKind(kind)
        val old=read(c,normalized).firstOrNull { it.source==entry.source } ?: return
        val value=entry.copy(time=old.time)
        if(value!=old) record(c,normalized,value)
    }
    @Synchronized fun clear(c: Context, kind: String?) {
        if(kind==null) { kinds.forEach { rawWrite(c,it,emptyList()) }; rawWrite(c,"缓存",emptyList()) }
        else if(normalizedKind(kind)=="下载") { rawWrite(c,"下载",emptyList()); rawWrite(c,"缓存",emptyList()) }
        else rawWrite(c,normalizedKind(kind),emptyList())
    }
    @Synchronized fun remove(c: Context, kind: String, source: String) = write(c,normalizedKind(kind),read(c,kind).filter { it.source!=source })
    @Synchronized fun removeTaskDownloads(c: Context, taskId: String) {
        write(c, "下载", read(c, "下载").filterNot { entry ->
            runCatching { TorrentTasks.taskIdForSource(entry.source) == taskId }.getOrDefault(false)
        })
    }
}

@Composable fun HistoryScreen(onOpen: (String, HistoryEntry) -> Unit) {
    val context = LocalContext.current
    var kind by remember { mutableStateOf("搜索") }
    var revision by remember { mutableIntStateOf(0) }
    var selected by remember(kind) { mutableStateOf(emptySet<String>()) }
    var clear by remember { mutableStateOf(false) }
    val normalizedKind = if (kind == "任务") "下载" else kind
    val rows = remember(kind, revision) { HistoryStore.read(context, normalizedKind).map { normalizedKind to it } }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            HistoryStore.sections.forEachIndexed { index, section ->
                SegmentedButton(
                    selected = kind == section,
                    onClick = { kind = section; selected = emptySet(); revision++ },
                    shape = SegmentedButtonDefaults.itemShape(index, HistoryStore.sections.size)
                ) { Text(section) }
            }
        }
        com.omniplayer.core.ui.ManagementSelectionActions(
            selectedCount = selected.size,
            onSelectAll = { selected = rows.map { it.second.source }.toSet() },
            onClearSelection = { selected = emptySet() },
            onDeleteSelected = {
                selected.forEach { HistoryStore.remove(context, normalizedKind, it) }
                selected = emptySet()
                revision++
            },
            onClearAll = { clear = true }
        )
        if (rows.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.Center) { Text("暂无记录") }
        } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(rows, key = { it.first + ":" + it.second.source }) { (recordKind, entry) ->
                val timestamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA).format(java.util.Date(entry.time))
                val detail = when (recordKind) {
                    "播放" -> "播放 · ${historyTime(entry.position)} / ${historyTime(entry.duration)} · $timestamp"
                    "下载" -> "下载 · ${entry.status} · ${if (entry.size > 0) (entry.done * 100 / entry.size).coerceIn(0, 100).toString() + "%" else "等待元数据"} · $timestamp"
                    else -> "搜索 · $timestamp"
                }
                ListItem(
                    headlineContent = { Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingContent = {
                        Checkbox(entry.source in selected, { checked -> selected = if (checked) selected + entry.source else selected - entry.source })
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("${recordKind}记录", entry.source))
                                android.widget.Toast.makeText(context, "已复制", android.widget.Toast.LENGTH_SHORT).show()
                            }) { Icon(Icons.Default.ContentCopy, "复制") }
                            IconButton(onClick = { HistoryStore.remove(context, recordKind, entry.source); revision++ }) {
                                Icon(Icons.Default.Delete, "删除记录")
                            }
                        }
                    },
                    modifier = Modifier.clickable { onOpen(recordKind, entry) }
                )
            }
        }
    }
    if (clear) AlertDialog(
        onDismissRequest = { clear = false },
        title = { Text("清空${kind}历史？") },
        text = { Text("只删除当前类别的记录。") },
        confirmButton = { TextButton(onClick = { HistoryStore.clear(context, normalizedKind); revision++; clear = false }) { Text("确认清空") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("取消") } }
    )
}
fun historyTime(value: Long): String = "%02d:%02d:%02d".format(value.coerceAtLeast(0)/3600000,value.coerceAtLeast(0)/60000%60,value.coerceAtLeast(0)/1000%60)
