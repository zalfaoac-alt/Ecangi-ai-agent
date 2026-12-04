package org.ecangi.agent.cleanv2.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

internal const val CHAT_TOP_BAR_TITLE = "Eagle"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTopBar(
    onShowHistory: () -> Unit,
    onNewChat: () -> Unit,
    onTemporaryChat: () -> Unit = {},
    onShowMemory: () -> Unit,
    onShowSettings: () -> Unit,
    busy: Boolean = false,
    extraAction: @Composable () -> Unit = {}
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onShowHistory, enabled = !busy) {
                Icon(Icons.Default.Menu, contentDescription = "History")
            }
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(CHAT_TOP_BAR_TITLE, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }
        },
        actions = {
            extraAction()
            IconButton(onClick = onNewChat, enabled = !busy) {
                Icon(Icons.Default.Add, contentDescription = "New Chat")
            }
            IconButton(onClick = onTemporaryChat, enabled = !busy) { Text("🕶") }  // temporary chat: not saved
            IconButton(onClick = onShowMemory) {
                Icon(Icons.Default.Info, contentDescription = "Memory")
            }
            IconButton(onClick = onShowSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Settings")
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    )
}
