package com.omniplayer.core.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Shared bulk-selection actions for independent feature libraries and task collections. */
@Composable
fun ManagementSelectionActions(
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onDeleteSelected: () -> Unit,
    onClearAll: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(modifier) {
        TextButton(onClick = onSelectAll) { Text("全选") }
        TextButton(onClick = onClearSelection) { Text("取消选择") }
        TextButton(enabled = selectedCount > 0, onClick = onDeleteSelected) { Text("删除所选 ($selectedCount)") }
        if (onClearAll != null) TextButton(onClick = onClearAll) { Text("清空") }
    }
}
