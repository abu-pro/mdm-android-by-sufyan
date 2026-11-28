package com.sufyan.mdm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/** Connection-count choices shared by Settings and the Add dialog. 0 = engine default. */
val CONNECTION_OPTIONS: List<Pair<Int, String>> = listOf(
    0 to "Default (8)",
    1 to "1",
    4 to "4",
    8 to "8",
    16 to "16",
    32 to "32"
)

/** Video-quality choices for yt-dlp downloads (Settings). */
val VIDEO_QUALITY_OPTIONS: List<Pair<String, String>> = listOf(
    "360" to "360p",
    "720" to "720p",
    "best" to "Best"
)

/**
 * One tappable field for a multi-choice setting (Fix Round 1): the field
 * shows the current value; tapping it opens a dropdown list to pick from.
 * Replaces the old rows of option chips in Settings and the Add dialog.
 */
@Composable
fun <T> OptionSelector(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == selected }?.second
        ?: selected.toString()
    Box(modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(selectedLabel)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = "Choose")
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            for ((value, label) in options) {
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        onSelect(value)
                        expanded = false
                    },
                    leadingIcon = if (value == selected) {
                        { Icon(Icons.Filled.Check, contentDescription = "Selected") }
                    } else {
                        null
                    }
                )
            }
        }
    }
}
