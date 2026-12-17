package com.omniplayer.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.omniplayer.core.FeatureCacheRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FeatureCacheManagementCard(featureId: String? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val handlers = remember(featureId) {
        FeatureCacheRegistry.all().filter { featureId == null || it.featureId == featureId }
    }
    var sizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var showDialog by remember { mutableStateOf(false) }
    var selected by remember(featureId) { mutableStateOf(setOfNotNull(featureId)) }
    var clearing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun refreshSizes() {
        scope.launch {
            sizes = withContext(Dispatchers.IO) {
                handlers.associate { it.featureId to runCatching { it.sizeBytes(context) }.getOrDefault(0L) }
            }
        }
    }

    LaunchedEffect(handlers) { refreshSizes() }

    val single = handlers.singleOrNull()
    Card(
        modifier = Modifier.fillMaxWidth().height(48.dp).clickable {
            selected = setOfNotNull(featureId)
            message = ""
            showDialog = true
            refreshSizes()
        },
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp, pressedElevation = 0.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (single == null) "缓存管理" else "清除缓存",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { if (!clearing) showDialog = false },
            title = { Text(if (single == null) "缓存管理" else "${single.title}缓存") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("清理只移除缓存，不会删除已下载的内容。", style = MaterialTheme.typography.bodyMedium)
                    handlers.forEach { handler ->
                        val checked = handler.featureId in selected
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = featureId == null && !clearing) {
                                selected = if (checked) selected - handler.featureId else selected + handler.featureId
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (featureId == null) {
                                Checkbox(checked = checked, enabled = !clearing, onCheckedChange = {
                                    selected = if (it) selected + handler.featureId else selected - handler.featureId
                                })
                            }
                            Column(Modifier.weight(1f)) {
                                Text(handler.title, style = MaterialTheme.typography.titleSmall)
                                Text("${formatCacheSize(sizes[handler.featureId] ?: 0L)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (clearing) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("正在清理缓存…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = selected.isNotEmpty() && !clearing, onClick = {
                    val featureIds = selected.toList()
                    clearing = true
                    message = ""
                    scope.launch {
                        val result = runCatching { featureIds.forEach { FeatureCacheRegistry.clear(context, it) } }
                        clearing = false
                        result.onSuccess {
                            showDialog = false
                            refreshSizes()
                        }.onFailure {
                            message = it.message ?: "缓存清理失败"
                            refreshSizes()
                        }
                    }
                }) { Text("清除所选缓存") }
            },
            dismissButton = { TextButton(enabled = !clearing, onClick = { showDialog = false }) { Text("取消") } }
        )
    }
}

private fun formatCacheSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
