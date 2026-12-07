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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import org.ecangi.agent.R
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
    val temporaryChatLabel = stringResource(R.string.eagle_top_temporary)
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onShowHistory, enabled = !busy) {
                Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.eagle_top_history))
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
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.eagle_top_new))
            }
            IconButton(onClick = onTemporaryChat, enabled = !busy,
                modifier = Modifier.semantics { contentDescription = temporaryChatLabel }) {
                Text("🕶")
            }
            IconButton(onClick = onShowMemory) {
                Icon(Icons.Default.Info, contentDescription = stringResource(R.string.eagle_top_memory))
            }
            IconButton(onClick = onShowSettings) {
                Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.eagle_top_settings))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    )
}
