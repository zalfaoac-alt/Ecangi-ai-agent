package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.CommitmentAlerts
import org.ecangi.agent.iaaa.promises.CommitmentAnswers
import org.ecangi.agent.iaaa.promises.CommitmentConflicts
import org.ecangi.agent.iaaa.promises.CommitmentPeople
import org.ecangi.agent.iaaa.promises.CommitmentPriority
import org.ecangi.agent.iaaa.promises.CommitmentRuntime
import org.ecangi.agent.iaaa.promises.CommitmentSource
import org.ecangi.agent.iaaa.promises.CommitmentState
import org.ecangi.agent.iaaa.promises.CommitmentWording
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.SourceOutcome

private const val FIRST_ROWS = 7
private const val PEOPLE_ROWS = 10

/** The two doors to the automatic follow-up: what it sees across every source, and what it may do. */
@Composable
internal fun commitmentButtons(records: List<PromiseRecord>, refresh: () -> Unit) {
    var overview by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { refresh(); overview = true }, modifier = Modifier.testTag("commit-overview")) {
            Text(stringResource(R.string.commit_overview))
        }
        TextButton(onClick = { settings = true }, modifier = Modifier.testTag("commit-settings")) {
            Text(stringResource(R.string.commit_settings))
        }
    }
    if (overview) commitmentOverview(records) { overview = false }
    if (settings) commitmentSettings { settings = false }
}

@Composable
private fun commitmentOverview(records: List<PromiseRecord>, onClose: () -> Unit) {
    val context = LocalContext.current
    val wording = remember(context) { CommitmentAlerts.wording(context) }
    val state = remember(records) { CommitmentRuntime.get(context).states.load() }
    val now = remember(records) { System.currentTimeMillis() }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(stringResource(R.string.commit_overview)) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.promises_close)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("commit-overview-dialog"),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val first = CommitmentPriority.rank(records, now).take(FIRST_ROWS)
                section(R.string.commit_first, first.map { "• " + wording.line(it.row) })
                section(R.string.commit_conflicts, CommitmentConflicts.find(records, emptyList(), now)
                    .map { "⚠ " + wording.conflict(it) })
                section(R.string.commit_people, CommitmentPeople.all(records).filter { it.owed.size + it.owes.size > 0 }
                    .take(PEOPLE_ROWS).map { wording.say(R.string.commit_person, it.name, it.owed.size, it.owes.size) })
                HorizontalDivider()
                section(R.string.commit_checked, sources(state, wording))
            }
        })
}

@Composable
private fun section(title: Int, lines: List<String>) {
    if (lines.isEmpty()) return
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
}

/** Each source with its last honest result, so "nothing found" is never confused with "could not look". */
internal fun sources(state: CommitmentState, wording: CommitmentWording): List<String> =
    CommitmentSource.entries.map { source ->
        val last = state.reports[source]
        val outcome = if (!state.settings.allows(source)) SourceOutcome.OFF else last?.outcome ?: SourceOutcome.NEVER
        val time = last?.takeIf { outcome != SourceOutcome.OFF }?.let { " · " + CommitmentAnswers.time(it.at) }
        wording.source(source) + ": " + wording.outcome(outcome) + time.orEmpty()
    }
