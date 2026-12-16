package com.omniplayer.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.dp
import java.io.File

/** Shared in-app directory chooser with bounded navigation, explicit selection and cancellation. */
@Composable
fun DeviceDirectoryBrowserDialog(
    title: String,
    initialDirectory: File,
    navigationRoot: File = initialDirectory,
    onSelected: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val root = remember(navigationRoot) { runCatching { navigationRoot.canonicalFile }.getOrDefault(navigationRoot.absoluteFile) }
    val start = remember(initialDirectory, root) {
        runCatching { initialDirectory.canonicalFile }.getOrDefault(root).let { candidate ->
            if (candidate == root || candidate.path.startsWith(root.path + File.separator)) candidate else root
        }
    }
    var currentPath by remember(root, start) { mutableStateOf(start.absolutePath) }
    val current = remember(currentPath) { runCatching { File(currentPath).canonicalFile }.getOrDefault(root) }
    val parent = current.parentFile
    val canGoUp = current != root && parent != null && parent.path.startsWith(root.path + File.separator)
    val directories = remember(currentPath) {
        current.listFiles().orEmpty()
            .filter { it.isDirectory && it.canRead() && !it.name.startsWith(".") }
            .sortedBy { it.name.lowercase() }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Row(Modifier.fillMaxWidth()) {
                    TextButton(enabled = canGoUp, onClick = { currentPath = parent!!.absolutePath }) { Text("返回上级") }
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
                Text(current.absolutePath, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(directories, key = { it.absolutePath }) { directory ->
                        TextButton(onClick = { currentPath = directory.absolutePath }, modifier = Modifier.fillMaxWidth()) {
                            Text("📁 ${directory.name}", modifier = Modifier.fillMaxWidth(), maxLines = 1)
                        }
                    }
                }
                Button(onClick = { onSelected(current) }, modifier = Modifier.fillMaxWidth()) { Text("选择此文件夹") }
            }
        }
    }
}
