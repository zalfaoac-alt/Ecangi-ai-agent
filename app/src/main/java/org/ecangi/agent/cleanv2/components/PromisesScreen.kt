package org.ecangi.agent.cleanv2.components

import android.content.ActivityNotFoundException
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromisePublication
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseScan
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.screen.ScreenPolicy

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PromisesScreen(
    approvals: SessionToolApproval, onClose: () -> Unit, scanEntry: PromisePublication.Entry? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val registry = ModuleRegistry.activeOrNull()
    val picker = remember(context) { PromisesReminder(context) }
    DisposableEffect(picker) {
        picker.attach()
        onDispose { picker.close() }
    }
    val store = remember(context) { PromiseStore(context.filesDir) }
    var records by remember { mutableStateOf(emptyList<PromiseRecord>()) }
    var notice by remember { mutableStateOf<PromisesNotice?>(null) }
    var scanSummary by rememberSaveable { mutableStateOf(intArrayOf(0, -1)) }
    var scanAccount by rememberSaveable { mutableStateOf<String?>(null) }
    fun saveScan(result: PromisesNotice, account: String? = null) {
        scanSummary = intArrayOf(result.resource, result.count ?: -1)
        scanAccount = account
    }
    var busy by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    val stopped = rememberServiceStopped()
    var nextScan by remember(registry, scanEntry) {
        mutableStateOf<Pair<ModuleRegistry.OperationGeneration, PromiseScan.Continuation>?>(null)
    }
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var accountMenu by remember { mutableStateOf(false) }
    val accountScopes = PromisesPresentation.scopes(records, scanAccount)
    val visibleScope = selection?.takeIf { it in accountScopes } ?: accountScopes.firstOrNull().orEmpty()
    suspend fun refresh() {
        records = withContext(Dispatchers.IO) { store.load() }
        loaded = true
    }
    LaunchedEffect(store) {
        try { refresh() }
        catch (error: CancellationException) { throw error }
        catch (_: Exception) { notice = PromisesNotice(R.string.promises_load_failed) }
        finally { busy = false }
    }
    fun change(record: PromiseRecord, status: PromiseStatus) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                val persisted = withContext(Dispatchers.IO) { store.setStatus(record.id, status) }
                if (!persisted) notice = PromisesNotice(R.string.promises_update_failed)
                refresh()
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { notice = PromisesNotice(R.string.promises_update_failed) }
            finally { busy = false }
        }
    }
    fun scan(older: Boolean) {
        if (busy || stopped) return
        val lease = (scanEntry?.registry ?: registry)?.let { target ->
            PromisePublication.admit(target) { scanEntry != null || ModuleRegistry.activeOrNull() === target }
        }
        val admitted = lease?.generation
        val continuation = nextScan?.takeIf { older && it.first == admitted }?.second
        val unavailable = when {
            lease == null -> R.string.promises_module_unavailable
            older && continuation == null -> R.string.promises_scan_stopped
            else -> null
        }
        if (unavailable != null) {
            nextScan = null
            notice = null
            saveScan(PromisesNotice(unavailable))
            return
        }
        val activeLease = checkNotNull(lease)
        if (!older) nextScan = null
        busy = true
        notice = null
        saveScan(PromisesNotice(R.string.promises_scan_stopped))
        scope.launch {
            try {
                val scan = withContext(Dispatchers.IO) {
                    ScreenPolicy.stoppable {
                        val app = context.applicationContext
                        if (scanEntry == null) PromiseScan.run(app, approvals, activeLease, continuation)
                        else scanEntry.scan(app, approvals, activeLease, continuation)
                    }
                }
                refresh()
                nextScan = scan.continuation?.let { checkNotNull(admitted) to it }
                scan.sourceAccount?.let { selection = it }
                saveScan(PromisesPresentation.scanNotice(scan.added, false, scan.partial), scan.sourceAccount)
            } catch (_: PromiseScan.Unavailable) {
                saveScan(PromisesNotice(R.string.promises_module_unavailable))
            } catch (error: CancellationException) {
                currentCoroutineContext().ensureActive()
                saveScan(PromisesNotice(R.string.promises_scan_stopped))
            } catch (_: PromiseScan.NotConnected) {
                saveScan(PromisesPresentation.scanNotice(null, true))
            } catch (_: Exception) {
                saveScan(PromisesPresentation.scanNotice(null, false))
            } finally { busy = false }
        }
    }
    fun reminder(record: PromiseRecord) {
        if (busy || stopped) return
        picker.choose(record, registry, { notice = it }) { request ->
            if (!busy) {
                busy = true
                notice = null
                scope.launch {
                    try { notice = picker.register(request, store, registry); refresh() }
                    catch (error: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        notice = PromisesNotice(R.string.promises_reminder_unconfirmed)
                    } catch (_: Exception) {
                        notice = PromisesNotice(R.string.promises_reminder_unconfirmed)
                    } finally { busy = false }
                }
            }
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("promises-screen")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.promises_title), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onClose, modifier = Modifier.testTag("promises-close")) {
                        Text(stringResource(R.string.promises_close))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { scan(false) }, enabled = !busy && !stopped,
                        modifier = Modifier.testTag("promises-scan")) {
                        Text(stringResource(R.string.promises_scan))
                    }
                    if (nextScan != null) TextButton(onClick = { scan(true) }, enabled = !busy && !stopped,
                        modifier = Modifier.testTag("promises-scan-older")) {
                        Text(stringResource(R.string.promises_scan_older))
                    }
                }
                Text(stringResource(R.string.promises_scan_scope),
                    if (loaded) Modifier.testTag("promises-loaded") else Modifier)
                if (accountScopes.isNotEmpty()) Box {
                    val label = promiseAccountLabel(visibleScope, accountScopes)
                    if (accountScopes.size == 1) Text(label, Modifier.testTag("promises-account-scope"))
                    else TextButton(enabled = !busy, onClick = { accountMenu = true },
                        modifier = Modifier.testTag("promises-account-scope")) { Text(label) }
                    DropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                        accountScopes.forEach { scope ->
                            DropdownMenuItem(text = { Text(promiseAccountLabel(scope, accountScopes)) },
                                onClick = { selection = scope; accountMenu = false })
                        }
                    }
                }
                if (records.any { it.status == PromiseStatus.OPEN && it.sourceAccount.orEmpty() == visibleScope }) {
                    Text(stringResource(R.string.promises_mail_account_note),
                        style = MaterialTheme.typography.bodySmall)
                }
                val matchesVisibleAccount = scanAccount == null || scanAccount == visibleScope
                val latestScan = scanSummary[0].takeIf { !busy && it != 0 && matchesVisibleAccount }
                    ?.let { PromisesNotice(it, scanSummary[1].takeIf { count -> count >= 0 }) }
                (notice ?: latestScan)?.let {
                    val message = if (it.count == null) stringResource(it.resource)
                    else stringResource(it.resource, it.count)
                    Text(it.detail?.let { detail -> "$message\n$detail" } ?: message,
                        Modifier.testTag("promises-notice"))
                }
                LazyColumn(
                    Modifier.weight(1f).testTag("promises-list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (kind in PromiseKind.entries) {
                        val section = if (kind == PromiseKind.OWED_BY_OWNER) "owner" else "other"
                        val title = if (kind == PromiseKind.OWED_BY_OWNER) R.string.promises_i_owe
                        else R.string.promises_owed_to_me
                        val rows = PromisesPresentation.open(records, kind, visibleScope)
                        item {
                            Text(stringResource(title), Modifier.testTag("promises-section-$section"),
                                style = MaterialTheme.typography.titleMedium)
                        }
                        if (rows.isEmpty() && loaded) item {
                            Text(stringResource(R.string.promises_empty), Modifier.testTag("promises-empty-$section"))
                        }
                        items(rows, key = { it.id }) { item ->
                            Card(Modifier.fillMaxWidth().testTag("promise-${item.id}")) {
                                Column(Modifier.padding(12.dp)) {
                                    Text("${item.counterpartyName} <${item.counterpartyAddress}>")
                                    Text(item.what)
                                    PromisesPresentation.reviewNotice(item)?.let {
                                        Text(stringResource(it), Modifier.testTag("promise-review-${item.id}"))
                                    }
                                    Text(stringResource(R.string.promises_evidence, item.evidenceQuote),
                                        Modifier.testTag("promise-evidence-${item.id}"),
                                        style = MaterialTheme.typography.bodySmall)
                                    Text(item.due?.let(PromisesPresentation::date)
                                        ?: stringResource(R.string.promises_no_due))
                                    FlowRow {
                                        val mailUrl = PromisesPresentation.mailUrl(item.sourceThreadId)
                                        TextButton(enabled = mailUrl != null, onClick = {
                                            mailUrl?.let {
                                                try {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it)))
                                                } catch (_: ActivityNotFoundException) {
                                                    notice = PromisesNotice(R.string.promises_open_failed)
                                                } catch (_: SecurityException) {
                                                    notice = PromisesNotice(R.string.promises_open_failed)
                                                }
                                            }
                                        }) { Text(stringResource(R.string.promises_view_mail)) }
                                        TextButton(onClick = { change(item, PromiseStatus.DONE) }, enabled = !busy,
                                            modifier = Modifier.testTag("promise-done-${item.id}")) {
                                            Text(stringResource(R.string.promises_done))
                                        }
                                        TextButton(onClick = { change(item, PromiseStatus.DISMISSED) }, enabled = !busy,
                                            modifier = Modifier.testTag("promise-dismiss-${item.id}")) {
                                            Text(stringResource(R.string.promises_dismiss))
                                        }
                                        TextButton(onClick = { reminder(item) }, enabled = !busy && !stopped) {
                                            Text(stringResource(R.string.promises_remind))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun promiseAccountLabel(scope: String, all: List<String>): String =
    if (scope.isEmpty()) stringResource(R.string.promises_legacy_account)
    else stringResource(R.string.promises_mail_account, PromisesPresentation.scopeSuffix(scope, all))
