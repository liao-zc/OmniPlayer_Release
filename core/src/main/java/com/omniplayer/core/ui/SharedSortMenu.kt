package com.omniplayer.core.ui

import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.Icons
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** One sorting control shared by feature lists. Selecting the active key flips its direction. */
@Composable
fun SharedSortMenu(
    options: List<String>,
    selected: String,
    descending: Boolean,
    descriptionPrefix: String,
    onSelect: (field: String, descending: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    iconDescription: String = "排序"
) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        IconButton(
            onClick = { expanded = true },
            modifier = modifier.semantics {
                contentDescription = "$descriptionPrefix$selected ${if (descending) "降序" else "升序"}"
            }
        ) { Icon(Icons.AutoMirrored.Filled.Sort, iconDescription) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                val direction = if (selected == option) if (descending) "↓" else "↑" else ""
                DropdownMenuItem(
                    text = { Text(if (selected == option) "✓ $option $direction" else option) },
                    onClick = {
                        onSelect(option, if (selected == option) !descending else true)
                        expanded = false
                    }
                )
            }
        }
    }
}
