package com.omniplayer.core.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    Row(modifier.horizontalScroll(rememberScrollState())) {
        TextButton(onClick = onSelectAll, contentPadding = PaddingValues(horizontal = 5.dp)) { Text("全选", fontSize = 12.sp, softWrap = false) }
        TextButton(onClick = onClearSelection, contentPadding = PaddingValues(horizontal = 5.dp)) { Text("取消选择", fontSize = 12.sp, softWrap = false) }
        TextButton(enabled = selectedCount > 0, onClick = onDeleteSelected, contentPadding = PaddingValues(horizontal = 5.dp)) { Text("删除所选 ($selectedCount)", fontSize = 12.sp, softWrap = false) }
        if (onClearAll != null) TextButton(onClick = onClearAll, contentPadding = PaddingValues(horizontal = 5.dp)) { Text("清空", fontSize = 12.sp, softWrap = false) }
    }
}
