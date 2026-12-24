package org.ecangi.agent.cleanv2.components

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.CommitmentLabels
import org.ecangi.agent.iaaa.promises.CommitmentLifecycle
import org.ecangi.agent.iaaa.promises.CommitmentOwner
import org.ecangi.agent.iaaa.promises.CommitmentPriority
import org.ecangi.agent.iaaa.promises.CommitmentRuntime
import org.ecangi.agent.iaaa.promises.CommitmentTrack
import org.ecangi.agent.iaaa.promises.PromiseRecord

/** What the automatic follow-up knows about one commitment, and every decision the owner can take about it. */
@Composable
internal fun commitmentDetails(row: PromiseRecord, refresh: () -> Unit) {
    val context = LocalContext.current
    // What is shown changes on the main thread only.
    val scope = rememberCoroutineScope { Dispatchers.Main.immediate }
    val track = CommitmentLifecycle.trackOf(row)
    val decide: (CommitmentOwner.Decision) -> Unit = { decision ->
        scope.launch {
            CommitmentRuntime.get(context).decide(row.id, decision)
            refresh()
        }
    }
    Column {
        commitmentFacts(row, track)
        commitmentQuestion(track, decide)
        if (track.draft.isNotEmpty()) commitmentDraft(track.draft) { share(context, track.draft) }
        commitmentMenu(row, decide)
    }
}

@Composable
private fun commitmentFacts(row: PromiseRecord, track: CommitmentTrack) {
    val small = MaterialTheme.typography.bodySmall
    val reasons = CommitmentPriority.rank(listOf(row), System.currentTimeMillis()).firstOrNull()?.reasons.orEmpty()
    val why = reasons.map { stringResource(CommitmentLabels.reason(it)) }
    Text((listOf(stringResource(CommitmentLabels.stage(track.stage))) + why).joinToString(" · "),
        Modifier.testTag("commit-stage-${row.id}"), style = MaterialTheme.typography.labelLarge)
    if (track.condition.isNotEmpty()) Text(stringResource(R.string.commit_condition, track.condition), style = small)
    // A date read from words the calendar rules could not prove is shown with those words.
    if (row.due != null && !track.timing.verified && track.timing.words.isNotEmpty()) {
        Text(stringResource(R.string.commit_due_read, track.timing.words), style = small)
    }
    if (track.origin.label.isNotEmpty()) Text(stringResource(R.string.commit_from, track.origin.label), style = small)
}

@Composable
private fun commitmentQuestion(track: CommitmentTrack, decide: (CommitmentOwner.Decision) -> Unit) {
    val offered = track.suggestion ?: return
    Text(stringResource(R.string.commit_suggestion, stringResource(CommitmentLabels.stage(offered.stage)),
        offered.proof.quote), color = MaterialTheme.colorScheme.primary)
    Row {
        TextButton(onClick = { decide(now(CommitmentOwner.Action.ACCEPT_SUGGESTION)) }) {
            Text(stringResource(R.string.commit_yes))
        }
        TextButton(onClick = { decide(now(CommitmentOwner.Action.REJECT_SUGGESTION)) }) {
            Text(stringResource(R.string.commit_no))
        }
    }
}

@Composable
private fun commitmentDraft(draft: String, share: () -> Unit) {
    Text(stringResource(R.string.commit_draft, draft), style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = share) { Text(stringResource(R.string.commit_draft_share)) }
}

@Composable
private fun commitmentMenu(row: PromiseRecord, decide: (CommitmentOwner.Decision) -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.testTag("commit-more-${row.id}")) {
            Text(stringResource(R.string.commit_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            CommitmentLabels.menu.forEach { (action, label) ->
                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                    open = false
                    if (action == CommitmentOwner.Action.NEW_DATE) pickDate(context, row.due) {
                        decide(now(action).copy(due = it))
                    } else decide(now(action))
                })
            }
        }
    }
}

private fun now(action: CommitmentOwner.Action) = CommitmentOwner.Decision(action, System.currentTimeMillis())

private fun pickDate(context: Context, due: LocalDate?, chosen: (LocalDate) -> Unit) {
    val start = due ?: LocalDate.now(PromisesPresentation.beirut)
    DatePickerDialog(context, { _, year, month, day -> chosen(LocalDate.of(year, month + 1, day)) },
        start.year, start.monthValue - 1, start.dayOfMonth).show()
}

/** Opens Android's own share sheet: he picks the app, reads the text there and sends it himself, or not. */
private fun share(context: Context, draft: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, draft)
    context.startActivity(Intent.createChooser(send, null))
}
