package com.omniplayer.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Dialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File

/** Shared in-app file browser with visible parent navigation and cancellation. */
@Composable
fun DeviceFileBrowserDialog(
    title: String,
    extensions: Set<String>,
    initialDirectory: File,
    onSelected: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val root = remember(initialDirectory) { initialDirectory.canonicalFile }
    val currentPath = remember(initialDirectory) { mutableStateOf(root.absolutePath) }
    val current = remember(currentPath.value) { runCatching { File(currentPath.value).canonicalFile }.getOrDefault(root) }
    val parent = current.parentFile
    val canGoUp = current != root && parent != null && parent.path.startsWith(root.path + File.separator)
    val allowedExtensions = remember(extensions) { extensions.map { it.lowercase() }.toSet() }
    val rows = remember(currentPath.value, allowedExtensions) {
        current.listFiles().orEmpty().filter { entry ->
            entry.canRead() && !entry.name.startsWith(".") &&
                (entry.isDirectory || (entry.isFile && entry.extension.lowercase() in allowedExtensions))
        }.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Row(Modifier.fillMaxWidth()) {
                    TextButton(enabled = canGoUp, onClick = { currentPath.value = parent!!.absolutePath }) { Text("‹ 返回上级") }
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
                Text(current.absolutePath, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(rows, key = { it.absolutePath }) { entry ->
                        TextButton(onClick = { if (entry.isDirectory) currentPath.value = entry.absolutePath else onSelected(entry) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (entry.isDirectory) "📁 ${entry.name}" else entry.name, modifier = Modifier.fillMaxWidth(), maxLines = 1)
                        }
                    }
                }
                if (rows.isEmpty()) Text("此文件夹中没有可选文件", modifier = Modifier.padding(vertical = 12.dp))
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("返回") }
            }
        }
    }
}
