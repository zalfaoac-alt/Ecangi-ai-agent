package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal const val CHAT_TOP_BAR_TITLE = "Ignacio AI agent"

@Composable
fun ChatTopBar(
    onNewChat: () -> Unit,
    onShowMemory: () -> Unit,
    onShowSettings: () -> Unit,
    busy: Boolean = false
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.weight(1f)) {
            TextButton(onClick = { menuExpanded = true }) {
                Text(CHAT_TOP_BAR_TITLE, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium)
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Open menu",
                    modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(text = { Text("New chat") }, enabled = !busy,
                    onClick = { menuExpanded = false; onNewChat() })
                DropdownMenuItem(text = { Text("Memory") },
                    onClick = { menuExpanded = false; onShowMemory() })
                DropdownMenuItem(text = { Text("Settings") },
                    onClick = { menuExpanded = false; onShowSettings() })
            }
        }
        IconButton(onClick = onNewChat, enabled = !busy) {
            Icon(Icons.Default.Add, contentDescription = "New chat")
        }
        IconButton(onClick = onShowMemory) {
            Icon(Icons.Default.Memory, contentDescription = "Memory")
        }
        IconButton(onClick = onShowSettings) {
            Icon(Icons.Default.Settings, contentDescription = "Settings")
        }
    }
}
