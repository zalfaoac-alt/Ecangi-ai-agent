package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** One line of the menu or the settings: the same height, icon and place everywhere (UI-01, UI-04). */
@Composable
internal fun settingRow(title: String, icon: ImageVector, tag: String, onClick: () -> Unit) =
    NavigationDrawerItem(label = { Text(title) }, icon = { Icon(icon, contentDescription = null) },
        selected = false, modifier = Modifier.testTag(tag), onClick = onClick)

/** A line that opens a screen of its own; the open screen survives a turn of the phone. */
@Composable
internal fun opens(title: String, icon: ImageVector, tag: String, screen: @Composable (close: () -> Unit) -> Unit) {
    var open by rememberSaveable(tag) { mutableStateOf(false) }
    settingRow(title, icon, tag) { open = true }
    if (open) screen { open = false }
}

/** An on/off choice; a screen reader says it is a switch and whether it is on (ACC-01). */
@Composable
internal fun settingSwitch(title: String, icon: ImageVector, tag: String, on: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).testTag(tag)
        .toggleable(on, role = Role.Switch, onValueChange = change).padding(start = 16.dp, end = 24.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(title, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Switch(checked = on, onCheckedChange = null)
}
