package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.deepmemory.FolderGrants
import org.ecangi.agent.iaaa.promises.CommitmentAlerts
import org.ecangi.agent.iaaa.promises.CommitmentPace
import org.ecangi.agent.iaaa.promises.CommitmentRuntime
import org.ecangi.agent.iaaa.promises.CommitmentSettings
import org.ecangi.agent.iaaa.promises.CommitmentSource
import org.ecangi.agent.iaaa.promises.CommitmentWording
import org.ecangi.agent.iaaa.promises.health

private typealias Edit = ((CommitmentSettings) -> CommitmentSettings) -> Unit

/** The owner decides what the follow-up may read, how often it looks and when it speaks. Changes apply at once. */
@Composable
internal fun commitmentSettings(onClose: () -> Unit) {
    val context = LocalContext.current
    val runtime = remember(context) { CommitmentRuntime.get(context) }
    val wording = remember(context) { CommitmentAlerts.wording(context) }
    var now by remember { mutableStateOf(runtime.states.load().settings) }
    val edit: Edit = { change -> now = runtime.configure(change) }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(stringResource(R.string.commit_settings)) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.promises_close)) } },
        dismissButton = {
            TextButton(onClick = { runtime.roundNow() }, enabled = now.on, modifier = Modifier.why(WhyNot.first(!now.on to tr("شغّل المتابعة أولاً.")))) { Text(stringResource(R.string.commit_now)) }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("commit-settings-dialog"),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                choice(R.string.commit_on, now.on, "commit-on") { on -> edit { it.copy(on = on) } }
                HorizontalDivider()
                sourceChoices(now, wording, edit)
                HorizontalDivider()
                timing(now, wording, edit)
                HorizontalDivider()
                behaviour(now, edit)
                HorizontalDivider()
                Text(stringResource(R.string.commit_health), style = MaterialTheme.typography.titleSmall)
                Text(wording.health(runtime.states.load().health).joinToString("\n"), Modifier.testTag("commit-health"),
                    style = MaterialTheme.typography.bodySmall)
            }
        })
}

@Composable
private fun sourceChoices(now: CommitmentSettings, wording: CommitmentWording, edit: Edit) {
    Text(stringResource(R.string.commit_sources), style = MaterialTheme.typography.titleSmall)
    CommitmentSource.entries.forEach { source ->
        row(wording.source(source), source in now.sources, "commit-source-${source.name}") { on ->
            edit { it.copy(sources = if (on) it.sources + source else it.sources - source) }
        }
    }
    if (CommitmentSource.FILES in now.sources) {
        folders(R.string.commit_folders_allowed, R.string.commit_folder_allow, now.allowedFolders) { change ->
            edit { it.copy(allowedFolders = change(it.allowedFolders)) }
        }
        folders(R.string.commit_folders_blocked, R.string.commit_folder_block, now.blockedFolders) { change ->
            edit { it.copy(blockedFolders = change(it.blockedFolders)) }
        }
    }
}

/** Android's own folder picker. Eagle gets read access to that folder only, and it ends when he removes it here. */
@Composable
private fun folders(title: Int, add: Int, chosen: Set<String>, change: ((Set<String>) -> Set<String>) -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            change { it + uri.toString() }
        }
    }
    Text(stringResource(title), style = MaterialTheme.typography.labelLarge)
    if (chosen.isEmpty()) Text(stringResource(R.string.commit_folders_none), style = MaterialTheme.typography.bodySmall)
    chosen.forEach { folder ->
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(folderName(folder), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { change { it - folder }; FolderGrants.giveBack(context, listOf(folder)) }) { Text(stringResource(R.string.commit_folder_remove)) }
        }
    }
    TextButton(onClick = { picker.launch(null) }) { Text(stringResource(add)) }
}

private fun folderName(uri: String): String = DocumentsContract.getTreeDocumentId(Uri.parse(uri)).substringAfter(':')
    .ifEmpty { "/" }

@Composable
private fun timing(now: CommitmentSettings, wording: CommitmentWording, edit: Edit) {
    step(R.string.commit_search_every, wording.pace(now.search), "commit-search") {
        edit { it.copy(search = after(CommitmentPace.entries, it.search)) }
    }
    step(R.string.commit_alert_every, wording.pace(now.alerts), "commit-alerts") {
        edit { it.copy(alerts = after(CommitmentPace.entries, it.alerts)) }
    }
    choice(R.string.commit_brief_daily, now.briefing, "commit-brief") { on -> edit { it.copy(briefing = on) } }
    if (now.briefing) step(R.string.commit_brief_hour, org.ecangi.agent.iaaa.QuietHours.hour(now.briefingHour), "commit-brief-hour") {
        edit { it.copy(briefingHour = after(CommitmentSettings.BRIEFING_HOURS.toList(), it.briefingHour)) }
    }
    step(R.string.commit_days_before, now.daysBefore.toString(), "commit-days") {
        edit { it.copy(daysBefore = after(CommitmentSettings.DAYS_BEFORE.toList(), it.daysBefore)) }
    }
    step(R.string.commit_backfill, now.backfillDays.toString(), "commit-backfill") {
        edit { it.copy(backfillDays = after(CommitmentSettings.BACKFILL, it.backfillDays)) }
    }
}

@Composable
private fun behaviour(now: CommitmentSettings, edit: Edit) {
    choice(R.string.commit_escalate, now.escalate, "commit-escalate") { on -> edit { it.copy(escalate = on) } }
    choice(R.string.commit_auto_update, now.autoUpdate, "commit-auto") { on -> edit { it.copy(autoUpdate = on) } }
    choice(R.string.commit_drafts, now.drafts, "commit-drafts") { on -> edit { it.copy(drafts = on) } }
    choice(R.string.commit_learn, now.learn, "commit-learn") { on -> edit { it.copy(learn = on) } }
    Text(stringResource(R.string.commit_limits), style = MaterialTheme.typography.bodySmall)
}

/** The value after [value], starting again after the last one. */
internal fun <T> after(values: List<T>, value: T): T = values[(values.indexOf(value) + 1) % values.size]

@Composable
private fun choice(label: Int, on: Boolean, tag: String, change: (Boolean) -> Unit) =
    row(stringResource(label), on, tag, change)

@Composable
private fun row(label: String, on: Boolean, tag: String, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = change, modifier = Modifier.testTag(tag).named(label))
    }
}

@Composable
private fun step(label: Int, value: String, tag: String, next: () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        TextButton(onClick = next, modifier = Modifier.testTag(tag)) { Text(value) }
    }
}
