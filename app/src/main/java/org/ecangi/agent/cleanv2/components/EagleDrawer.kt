package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WorkOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R

/**
 * Owner's choice (Dec 10 2026): as few buttons as possible on the chat screen (menu, title, new chat); everything
 * else lives in this side menu, in the order he is most likely to need it.
 */
internal enum class DrawerEntry(val label: Int, val tag: String) {
    CHATS(R.string.drawer_chats, "drawer-chats"),
    TEMPORARY(R.string.drawer_temporary, "drawer-temporary"),
    MEMORY(R.string.drawer_memory, "drawer-memory"),
    BACKGROUND_TASKS(R.string.drawer_background_tasks, "drawer-background-tasks"),
    LONG_TASKS(R.string.drawer_long_tasks, "drawer-long-tasks"),
    VOICE(R.string.drawer_voice, "drawer-voice"),
    SETTINGS(R.string.drawer_settings, "drawer-settings");

    companion object {
        /** Pure: the entries shown; a temporary chat (no history, no files) offers no new temporary chat inside it. */
        fun shown(inTemporaryChat: Boolean): List<DrawerEntry> = values().filter { !(inTemporaryChat && it == TEMPORARY) }
    }
}

private fun icon(entry: DrawerEntry, muted: Boolean): ImageVector = when (entry) {
    DrawerEntry.CHATS -> Icons.Default.QuestionAnswer
    DrawerEntry.TEMPORARY -> Icons.Default.Description
    DrawerEntry.MEMORY -> Icons.Default.Info
    DrawerEntry.BACKGROUND_TASKS -> Icons.Default.WorkOutline
    DrawerEntry.LONG_TASKS -> Icons.Default.Checklist
    DrawerEntry.VOICE -> if (muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp
    DrawerEntry.SETTINGS -> Icons.Default.Settings
}

@Composable
internal fun EagleDrawerContent(
    inTemporaryChat: Boolean,
    voiceMuted: Boolean,
    onEntry: (DrawerEntry) -> Unit,
    filesAndPhotos: @Composable () -> Unit
) {
    ModalDrawerSheet(Modifier.testTag("eagle-drawer")) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Text("Eagle", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary)
            DrawerEntry.shown(inTemporaryChat).forEach { entry ->
                NavigationDrawerItem(
                    label = { Text(stringResource(entry.label)) },
                    icon = { Icon(icon(entry, voiceMuted), contentDescription = null) },
                    selected = entry == DrawerEntry.VOICE && !voiceMuted,
                    onClick = { onEntry(entry) },
                    modifier = Modifier.testTag(entry.tag)
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(stringResource(R.string.drawer_files_and_photos), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.padding(horizontal = 8.dp)) { filesAndPhotos() }
            Spacer(Modifier.height(24.dp))
        }
    }
}
