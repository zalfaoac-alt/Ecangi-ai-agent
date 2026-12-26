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
import androidx.compose.material.icons.filled.WorkOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import org.ecangi.agent.cleanv2.TextSize
import org.ecangi.agent.iaaa.QuietHours
import org.ecangi.agent.iaaa.governance.StrictLocal
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.platform.LocalContext
import org.ecangi.agent.iaaa.screen.FloatingButtons
import org.ecangi.agent.iaaa.screen.ScreenPolicy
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
    PROMISES(R.string.promises_title, "drawer-promises"),
    BACKGROUND_TASKS(R.string.drawer_background_tasks, "drawer-background-tasks"),
    LONG_TASKS(R.string.drawer_long_tasks, "drawer-long-tasks"),
    SETTINGS(R.string.drawer_settings, "drawer-settings");

    companion object {
        /** Pure: the entries shown; a temporary chat (no history, no files) offers no new temporary chat inside it. */
        fun shown(inTemporaryChat: Boolean): List<DrawerEntry> = values().filter {
            !inTemporaryChat || it !in setOf(TEMPORARY, PROMISES)
        }
    }
}

private fun icon(entry: DrawerEntry): ImageVector = when (entry) {
    DrawerEntry.CHATS -> Icons.Default.QuestionAnswer
    DrawerEntry.TEMPORARY -> Icons.Default.Description
    DrawerEntry.MEMORY -> Icons.Default.Info
    DrawerEntry.PROMISES -> Icons.Default.Checklist
    DrawerEntry.BACKGROUND_TASKS -> Icons.Default.WorkOutline
    DrawerEntry.LONG_TASKS -> Icons.Default.Checklist
    DrawerEntry.SETTINGS -> Icons.Default.Settings
}

@Composable
internal fun EagleDrawerContent(
    inTemporaryChat: Boolean,
    onEntry: (DrawerEntry) -> Unit,
    filesAndPhotos: @Composable () -> Unit
) {
    ModalDrawerSheet(Modifier.testTag("eagle-drawer")) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Text("Eagle", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary)
            if (!inTemporaryChat) PhoneTransferControls()
            DrawerEntry.shown(inTemporaryChat).forEach { entry ->
                NavigationDrawerItem(
                    label = { Text(stringResource(entry.label)) },
                    icon = { Icon(icon(entry), contentDescription = null) },
                    selected = false,
                    onClick = { onEntry(entry) },
                    modifier = Modifier.testTag(entry.tag)
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            ServiceControls()
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(stringResource(R.string.drawer_files_and_photos), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.padding(horizontal = 8.dp)) { filesAndPhotos() }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The owner's Stop state, following every change (his Stop, his «فعّل الخدمة», the menu). */
@Composable
internal fun rememberServiceStopped(): Boolean {
    var stopped by remember { mutableStateOf(ScreenPolicy.stopped.get()) }
    DisposableEffect(Unit) {
        val listener: (Boolean) -> Unit = { stopped = it }
        ScreenPolicy.addStopListener(listener); stopped = ScreenPolicy.stopped.get()
        onDispose { ScreenPolicy.removeStopListener(listener) }
    }
    return stopped
}

/** Stop / enable the service from inside Eagle, and the optional floating buttons (off by default). */
@Composable
private fun ServiceControls() {
    val context = LocalContext.current
    val stopped = rememberServiceStopped()
    var floating by remember { mutableStateOf(FloatingButtons.shown(context)) }
    NavigationDrawerItem(
        label = { Text(stringResource(if (stopped) R.string.drawer_service_enable else R.string.drawer_service_stop)) },
        icon = { Icon(if (stopped) Icons.Default.PlayArrow else Icons.Default.Stop, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-service"),
        onClick = { if (stopped) ScreenPolicy.resume(byOwner = true) else ScreenPolicy.stopAll(byOwner = true) })
    NavigationDrawerItem(
        label = { Text(stringResource(R.string.drawer_floating_buttons)) },
        icon = { Icon(Icons.Default.TouchApp, contentDescription = null) },
        badge = { Switch(checked = floating, onCheckedChange = null) },
        selected = false, modifier = Modifier.testTag("drawer-floating"),
        onClick = { floating = !floating; FloatingButtons.set(context, floating) })
    var language by remember { mutableStateOf(org.ecangi.agent.cleanv2.AppLanguage.current(context)) }
    var quiet by remember { mutableStateOf(QuietHours.preset(context)) }
    NavigationDrawerItem(
        label = { Text(QuietHours.title(language, quiet)) },
        icon = { Icon(Icons.Default.NotificationsOff, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-quiet-hours"),
        onClick = { quiet = QuietHours.next(quiet); QuietHours.set(context, quiet) })
    var local by remember { mutableStateOf(StrictLocal.on()) }
    NavigationDrawerItem(
        label = { Text(StrictLocal.title(language, local)) },
        icon = { Icon(Icons.Default.Language, contentDescription = null) },
        badge = { Switch(checked = local, onCheckedChange = null) },
        selected = false, modifier = Modifier.testTag("drawer-strict-local"),
        onClick = { local = !local; StrictLocal.set(context, local) })
    var accountsOpen by remember { mutableStateOf(false) }
    NavigationDrawerItem(
        label = { Text(AccountsText.title(language)) },
        icon = { Icon(Icons.Default.ManageAccounts, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-accounts"),
        onClick = { accountsOpen = true })
    if (accountsOpen) accountsDialog(language) { accountsOpen = false }
    NavigationDrawerItem(
        label = { Text(TextSize.title(language, TextSize.scale)) },
        icon = { Icon(Icons.Default.TextFields, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-text-size"),
        onClick = { TextSize.set(context, TextSize.next(TextSize.scale)) })
    NavigationDrawerItem(
        label = { Text(ThemeChoice.title(ThemeChoice.mode)) },
        icon = { Icon(Icons.Default.Contrast, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-theme"),
        onClick = { ThemeChoice.set(context, ThemeChoice.next(ThemeChoice.mode)) })
    NavigationDrawerItem(
        label = { Text(stringResource(R.string.drawer_language) + ": " + org.ecangi.agent.cleanv2.AppLanguage.label(language)) },
        icon = { Icon(Icons.Default.Language, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-language"),
        onClick = { val next = org.ecangi.agent.cleanv2.AppLanguage.next(language)
            if (org.ecangi.agent.cleanv2.AppLanguage.set(context, next)) language = next })
}

/** Shown above the message box only while the service is stopped: one tap enables it again. */
@Composable
internal fun ServiceStoppedBar() {
    if (!rememberServiceStopped()) return
    val stopSaved by ScreenPolicy.ownerStopDurable.collectAsState()
    if (!stopSaved) {
        Text(stringResource(R.string.drawer_stop_storage_failed),
            modifier = Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error)
        Button(onClick = { ScreenPolicy.stopAll(byOwner = true) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text(stringResource(R.string.drawer_stop_retry))
        }
    }
    val finishing by org.ecangi.agent.iaaa.learning.LearningPermit.unresolved.collectAsState()
    if (finishing) Text(stringResource(R.string.drawer_stop_finishing),
        modifier = Modifier.padding(horizontal = 12.dp).testTag("eagle-stop-finishing"),
        color = MaterialTheme.colorScheme.error)
    Button(onClick = { ScreenPolicy.resume(byOwner = true) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("eagle-enable-service")) {
        Icon(Icons.Default.PlayArrow, contentDescription = null)
        Text(stringResource(R.string.drawer_service_enable))
    }
}
