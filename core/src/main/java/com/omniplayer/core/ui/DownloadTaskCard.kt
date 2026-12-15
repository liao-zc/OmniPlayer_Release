package com.omniplayer.core.ui

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniplayer.core.media.DownloadTaskEstimate
import com.omniplayer.core.media.MediaDownloadTask
import java.util.Locale

/** Shared task card keeps controls, transfer progress, and status visually consistent. */
@Composable
fun DownloadTaskCard(
    task: MediaDownloadTask,
    selected: Boolean,
    inTrash: Boolean,
    onSelected: (Boolean) -> Unit,
    onPauseResume: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    actionEnabled: Boolean = true
) {
    val active = task.status in setOf("downloading", "queued")
    val nowElapsedMs = SystemClock.elapsedRealtime()
    val displayedSpeed = DownloadTaskEstimate.currentSpeed(
        task.speed,
        task.status,
        task.speedSampleAtElapsedMs,
        nowElapsedMs
    )
    val clickableModifier = if (onClick == null) modifier else modifier.clickable(onClick = onClick)
    Card(clickableModifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(selected, onSelected, modifier = Modifier.size(48.dp))
                Text(
                    task.title,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (inTrash) {
                    IconButton(onClick = onRestore, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Restore, "恢复") }
                    IconButton(onClick = onPurge, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.DeleteForever, "永久删除") }
                } else {
                    IconButton(onClick = onOpen, enabled = task.status != "deleting", modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.PlayArrow, "在线播放 ${task.title}")
                    }
                    IconButton(onClick = onPauseResume, enabled = actionEnabled && task.status != "completed" && task.status != "deleting", modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Default.Download,
                            if (active) "暂停下载 ${task.title}" else "开始或继续下载 ${task.title}",
                            tint = if (active) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Delete, "删除") }
                }
            }
            if (task.total > 0L) LinearProgressIndicator(
                progress = { task.progress.coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(3.dp)
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${formatBytes(task.bytes)}${if (task.total > 0L) "/${formatBytes(task.total)}" else ""} · ${formatBytes(displayedSpeed)}/s · ${task.progress}% · ${statusLabel(task.status)}",
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val etaSeconds = DownloadTaskEstimate.remainingSeconds(task.total, task.bytes, displayedSpeed)
                val eta = etaSeconds?.let(::formatDuration)
                if (eta != null) {
                    Icon(Icons.Default.Timer, contentDescription = "预计剩余时间", modifier = Modifier.size(14.dp).padding(start = 2.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(eta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun formatBytes(value: Long): String {
    if (value < 1024L) return "${value.coerceAtLeast(0)} B"
    val units = listOf("KB", "MB", "GB", "TB")
    var amount = value.toDouble()
    var unit = -1
    while (amount >= 1024.0 && unit < units.lastIndex) { amount /= 1024.0; unit++ }
    return "${String.format(Locale.US, "%.1f", amount).removeSuffix(".0")} ${units[unit]}"
}

private fun formatDuration(seconds: Long): String = when {
    seconds >= 3600 -> String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds % 3600 / 60, seconds % 60)
    else -> String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
}

private fun statusLabel(status: String): String = when (status) {
    "queued" -> "排队中"
    "downloading" -> "下载中"
    "paused" -> "已暂停"
    "completed" -> "已完成"
    "deleting" -> "删除中"
    else -> status.removePrefix("failed:").ifBlank { status }
}
