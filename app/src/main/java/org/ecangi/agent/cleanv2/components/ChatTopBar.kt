package org.ecangi.agent.cleanv2.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import org.ecangi.agent.cleanv2.tr

internal const val CHAT_TOP_BAR_TITLE = "Eagle"

/** Owner's choice: three controls only — the side menu, the title and a new chat. Everything else is in the menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTopBar(onOpenMenu: () -> Unit, onNewChat: () -> Unit, busy: Boolean = false) {
    CenterAlignedTopAppBar(
        navigationIcon = {
            IconButton(onClick = onOpenMenu, modifier = Modifier.testTag("eagle-menu")) {
                Icon(Icons.Default.Menu, contentDescription = tr("القائمة"))
            }
        },
        title = { Text(CHAT_TOP_BAR_TITLE, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary) },
        actions = {
            providerModeButton(enabled = !busy)
            IconButton(onClick = onNewChat, enabled = !busy, modifier = Modifier.why(WhyNot.answering(busy))) {
                Icon(Icons.Default.Add, contentDescription = tr("بدء محادثة جديدة"))
            }
        },
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
    )
}
