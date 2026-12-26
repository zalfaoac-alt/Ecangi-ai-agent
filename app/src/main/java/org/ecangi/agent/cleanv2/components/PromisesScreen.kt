package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.promises.CommitmentChannel
import org.ecangi.agent.iaaa.promises.CommitmentPeople
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromisePublication
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun promisesScreen(
    approvals: SessionToolApproval, onClose: () -> Unit, scanEntry: PromisePublication.Entry? = null
) {
    val context = LocalContext.current
    // What is shown changes on the main thread only.
    val scope = rememberCoroutineScope { Dispatchers.Main.immediate }
    val registry = ModuleRegistry.activeOrNull()
    val picker = remember(context) { PromisesReminder(context) }
    DisposableEffect(picker) {
        picker.attach()
        onDispose { picker.close() }
    }
    val store = remember(context) { PromiseStore(context.filesDir) }
    val summary = rememberSaveable { mutableStateOf(intArrayOf(0, -1)) }
    val account = rememberSaveable { mutableStateOf<String?>(null) }
    val selection = rememberSaveable { mutableStateOf<String?>(null) }
    val state = remember(store) { PromisesScreenState(summary, account, selection) }
    val scan = remember(registry, scanEntry) { PromisesScreenScan(state, registry, scanEntry) }
    LaunchedEffect(store) { withContext(Dispatchers.Main.immediate) { state.load(store) } }
    val stopped = rememberServiceStopped()
    val visibleScope = state.visibleScope()
    val actions = PromiseActions(
        change = { record, status -> state.change(scope, store, record, status) },
        reminder = { record -> state.remind(scope, store, picker, registry, record) },
        viewMail = { url ->
            if (!openPromiseMail(context, url)) state.notice = PromisesNotice(R.string.promises_open_failed)
        },
        refresh = { state.reload(scope, store) }
    )
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("promises-screen")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                promiseHeading(onClose)
                promiseScanButtons(!state.busy && !stopped, scan.hasOlder) { older ->
                    scan.run(scope, context.applicationContext, approvals, store, older)
                }
                commitmentButtons(state.records) { state.reload(scope, store) }
                Text(stringResource(R.string.promises_scan_scope),
                    if (state.loaded) Modifier.testTag("promises-loaded") else Modifier)
                promiseAccounts(state.choices(), visibleScope, state)
                if (state.hasOpen(visibleScope)) Text(stringResource(R.string.promises_mail_account_note),
                    style = MaterialTheme.typography.bodySmall)
                promiseNotice(state.displayNotice(visibleScope))
                LazyColumn(
                    Modifier.weight(1f).testTag("promises-list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (kind in PromiseKind.entries) {
                        val rows = PromisesPresentation.open(state.records, kind, visibleScope)
                        promiseSection(kind, rows, state.loaded, CardControls(state.busy, stopped, actions))
                    }
                }
            }
        }
    }
}

@Composable
private fun promiseHeading(onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.promises_title), style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = onClose, modifier = Modifier.testTag("promises-close")) {
            Text(stringResource(R.string.promises_close))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun promiseScanButtons(enabled: Boolean, hasOlder: Boolean, onScan: (Boolean) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onScan(false) }, enabled = enabled, modifier = Modifier.testTag("promises-scan").why(WhyNot.working(!enabled))) {
            Text(stringResource(R.string.promises_scan))
        }
        if (hasOlder) TextButton(onClick = { onScan(true) }, enabled = enabled,
            modifier = Modifier.testTag("promises-scan-older").why(WhyNot.working(!enabled))) {
            Text(stringResource(R.string.promises_scan_older))
        }
    }
}

@Composable
private fun promiseAccounts(accounts: List<String>, visible: String, state: PromisesScreenState) {
    var menu by remember { mutableStateOf(false) }
    if (accounts.isEmpty()) return
    Box {
        val label = promiseAccountLabel(visible, accounts, state.records)
        if (accounts.size == 1) Text(label, Modifier.testTag("promises-account-scope"))
        else TextButton(enabled = !state.busy, onClick = { menu = true },
            modifier = Modifier.testTag("promises-account-scope").why(WhyNot.working(state.busy))) { Text(label) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            accounts.forEach { account ->
                DropdownMenuItem(text = { Text(promiseAccountLabel(account, accounts, state.records)) },
                    onClick = { state.select(account); menu = false })
            }
        }
    }
}

@Composable
private fun promiseNotice(notice: PromisesNotice?) {
    if (notice == null) return
    val message = if (notice.count == null) stringResource(notice.resource)
    else stringResource(notice.resource, notice.count)
    Text(notice.detail?.let { "$message\n$it" } ?: message, Modifier.testTag("promises-notice"))
}

private class PromiseActions(
    val change: (PromiseRecord, PromiseStatus) -> Unit,
    val reminder: (PromiseRecord) -> Unit,
    val viewMail: (String) -> Unit,
    val refresh: () -> Unit
)

private class CardControls(val busy: Boolean, val stopped: Boolean, val actions: PromiseActions)

private fun LazyListScope.promiseSection(
    kind: PromiseKind, rows: List<PromiseRecord>, loaded: Boolean, controls: CardControls
) {
    val section = if (kind == PromiseKind.OWED_BY_OWNER) "owner" else "other"
    val title = if (kind == PromiseKind.OWED_BY_OWNER) R.string.promises_i_owe else R.string.promises_owed_to_me
    item {
        Text(stringResource(title), Modifier.testTag("promises-section-$section"),
            style = MaterialTheme.typography.titleMedium)
    }
    if (rows.isEmpty() && loaded) item {
        Text(stringResource(R.string.promises_empty), Modifier.testTag("promises-empty-$section"))
    }
    items(rows, key = { it.id }) { row -> promiseCard(row, controls) }
}

@Composable
private fun promiseCard(row: PromiseRecord, controls: CardControls) {
    Card(Modifier.fillMaxWidth().testTag("promise-${row.id}")) {
        Column(Modifier.padding(12.dp)) {
            Text(CommitmentPeople.label(row))
            Text(row.what)
            PromisesPresentation.evidenceNotice(row)?.let {
                val tag = if (row.needsReview) "promise-review" else "promise-proposal"
                Text(stringResource(it), Modifier.testTag("$tag-${row.id}"), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.promises_evidence, row.evidenceQuote),
                Modifier.testTag("promise-evidence-${row.id}"), style = MaterialTheme.typography.bodySmall)
            Text(row.due?.let(PromisesPresentation::date) ?: stringResource(R.string.promises_no_due))
            if (row.track != null) commitmentDetails(row, controls.actions.refresh)
            promiseCardActions(row, controls)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun promiseCardActions(row: PromiseRecord, controls: CardControls) {
    FlowRow {
        val url = PromisesPresentation.sourceUrl(row)
        TextButton(enabled = url != null, modifier = Modifier.why(WhyNot.first((url == null) to tr("لا رابط محفوظ لهذه الرسالة."))), onClick = { url?.let(controls.actions.viewMail) }) {
            Text(stringResource(R.string.promises_view_mail))
        }
        TextButton(onClick = { controls.actions.change(row, PromiseStatus.DONE) }, enabled = !controls.busy,
            modifier = Modifier.testTag("promise-done-${row.id}").why(WhyNot.working(controls.busy))) {
            Text(stringResource(R.string.promises_done))
        }
        TextButton(onClick = { controls.actions.change(row, PromiseStatus.DISMISSED) }, enabled = !controls.busy,
            modifier = Modifier.testTag("promise-dismiss-${row.id}").why(WhyNot.working(controls.busy))) {
            Text(stringResource(R.string.promises_dismiss))
        }
        TextButton(onClick = { controls.actions.reminder(row) }, enabled = !controls.busy && !controls.stopped, modifier = Modifier.why(WhyNot.first(controls.busy to WhyNot.WORKING, controls.stopped to tr("Eagle متوقّف الآن. شغّله أولاً.")))) {
            Text(stringResource(R.string.promises_remind))
        }
    }
}

private fun openPromiseMail(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

@Composable
private fun promiseAccountLabel(scope: String, all: List<String>, rows: List<PromiseRecord>): String =
    when (rows.firstOrNull { it.sourceAccount == scope }?.track?.origin?.channel) {
        CommitmentChannel.CHAT -> stringResource(R.string.commit_source_chats)
        CommitmentChannel.FILE -> stringResource(R.string.commit_source_files)
        CommitmentChannel.WHATSAPP -> stringResource(R.string.commit_source_whatsapp)
        else -> if (scope == PromisesPresentation.EVERYTHING) stringResource(R.string.commit_everything)
            else if (scope.isEmpty()) stringResource(R.string.promises_legacy_account)
            else stringResource(R.string.promises_mail_account, PromisesPresentation.scopeSuffix(scope, all))
    }
