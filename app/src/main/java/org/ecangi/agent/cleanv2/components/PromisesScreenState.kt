package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.util.Log
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.promises.CommitmentChannel
import org.ecangi.agent.iaaa.promises.PromisePublication
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseScan
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter

internal class PromisesScreenState(
    private val summary: MutableState<IntArray>,
    private val scannedAccount: MutableState<String?>,
    private val selection: MutableState<String?>
) {
    var records by mutableStateOf(emptyList<PromiseRecord>())
        private set
    var busy by mutableStateOf(true)
        private set
    var loaded by mutableStateOf(false)
        private set
    var notice by mutableStateOf<PromisesNotice?>(null)

    fun scopes(): List<String> = PromisesPresentation.scopes(records, scannedAccount.value)

    /** The choices offered: once something was found outside mail, everything together comes first. */
    fun choices(): List<String> {
        val channels = records.mapNotNull { it.track?.origin?.channel }
        val beyondMail = channels.any { it != CommitmentChannel.GMAIL }
        return if (beyondMail) listOf(PromisesPresentation.EVERYTHING) + scopes() else scopes()
    }

    fun visibleScope(): String {
        val choices = choices()
        return selection.value?.takeIf { it in choices } ?: choices.firstOrNull().orEmpty()
    }

    fun select(account: String) { selection.value = account }

    fun displayNotice(account: String): PromisesNotice? {
        val matchingAccount = scannedAccount.value == null || scannedAccount.value == account ||
            account == PromisesPresentation.EVERYTHING
        return notice ?: summary.value[0].takeIf { !busy && it != 0 && matchingAccount }?.let {
            PromisesNotice(it, summary.value[1].takeIf { count -> count >= 0 })
        }
    }

    fun saveScan(result: PromisesNotice, account: String? = null) {
        summary.value = intArrayOf(result.resource, result.count ?: -1)
        scannedAccount.value = account
    }

    suspend fun refresh(store: PromiseStore) {
        records = withContext(Dispatchers.IO) { store.load() }
        loaded = true
    }

    suspend fun load(store: PromiseStore) {
        try {
            runCatching { refresh(store) }.onFailure {
                notice = failureNotice(it, "load", R.string.promises_load_failed)
            }
        } finally {
            busy = false
        }
    }

    fun perform(scope: CoroutineScope, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try { operation() }
            finally { busy = false }
        }
    }
}

/** Shows what the automatic follow-up or a decision just changed. */
internal fun PromisesScreenState.reload(scope: CoroutineScope, store: PromiseStore) = perform(scope) {
    runCatching { refresh(store) }.onFailure { notice = failureNotice(it, "load", R.string.promises_load_failed) }
}

internal fun PromisesScreenState.hasOpen(account: String): Boolean =
    records.any { it.status == PromiseStatus.OPEN && shows(account, it) }

internal fun PromisesScreenState.change(
    scope: CoroutineScope, store: PromiseStore, record: PromiseRecord, status: PromiseStatus
) = perform(scope) {
    runCatching {
        val persisted = withContext(Dispatchers.IO) { store.setStatus(record.id, status) }
        if (!persisted) notice = PromisesNotice(R.string.promises_update_failed)
        refresh(store)
    }.onFailure { notice = failureNotice(it, "update", R.string.promises_update_failed) }
}

internal fun PromisesScreenState.remind(
    scope: CoroutineScope, store: PromiseStore, picker: PromisesReminder,
    registry: ModuleRegistry?, record: PromiseRecord
) {
    if (busy || ScreenPolicy.stopped.get()) return
    picker.choose(record, registry, { notice = it }) { request ->
        perform(scope) {
            runCatching {
                notice = picker.register(request, store, registry)
                refresh(store)
            }.onFailure {
                notice = if (it is CancellationException && currentCoroutineContext().isActive) {
                    PromisesNotice(R.string.promises_reminder_unconfirmed)
                } else failureNotice(it, "reminder", R.string.promises_reminder_unconfirmed)
            }
        }
    }
}

internal class PromisesScreenScan(
    private val state: PromisesScreenState,
    private val registry: ModuleRegistry?,
    private val entry: PromisePublication.Entry?
) {
    private var next by mutableStateOf<Pair<ModuleRegistry.OperationGeneration, PromiseScan.Continuation>?>(null)
    val hasOlder: Boolean get() = next != null

    fun run(scope: CoroutineScope, app: Context, approvals: SessionToolApproval, store: PromiseStore, older: Boolean) {
        if (state.busy || ScreenPolicy.stopped.get()) return
        val lease = (entry?.registry ?: registry)?.let { target ->
            PromisePublication.admit(target) { entry != null || ModuleRegistry.activeOrNull() === target }
        }
        val continuation = next?.takeIf { older && it.first == lease?.generation }?.second
        if (lease == null || older && continuation == null) {
            next = null
            state.notice = null
            val resource = if (lease == null) R.string.promises_module_unavailable else R.string.promises_scan_stopped
            state.saveScan(PromisesNotice(resource))
            return
        }
        if (!older) next = null
        state.saveScan(PromisesNotice(R.string.promises_scan_stopped))
        state.perform(scope) { read(app, approvals, store, lease, continuation) }
    }

    private suspend fun read(app: Context, approvals: SessionToolApproval, store: PromiseStore,
        lease: PromisePublication.Lease, continuation: PromiseScan.Continuation?) {
        runCatching {
            val scan = withContext(Dispatchers.IO) {
                ScreenPolicy.stoppable {
                    if (entry == null) PromiseScan.run(app, approvals, lease, continuation)
                    else entry.scan(app, approvals, lease, continuation)
                }
            }
            state.refresh(store)
            next = scan.continuation?.let { lease.generation to it }
            scan.sourceAccount?.let(state::select)
            state.saveScan(PromisesPresentation.scanNotice(scan.added, false, scan.partial), scan.sourceAccount)
        }.onFailure { state.saveScan(scanFailure(it)) }
    }

    private suspend fun scanFailure(error: Throwable): PromisesNotice = when (error) {
        is PromiseScan.Unavailable -> PromisesNotice(R.string.promises_module_unavailable)
        is PromiseScan.NotConnected -> PromisesPresentation.scanNotice(null, true)
        is CancellationException -> {
            if (!currentCoroutineContext().isActive) throw error
            PromisesNotice(R.string.promises_scan_stopped)
        }
        is SpendMeter.BudgetReached -> PromisesNotice(R.string.promises_scan_budget)
        else -> failureNotice(error, "scan", R.string.promises_scan_failed)
    }
}

private fun failureNotice(error: Throwable, operation: String, resource: Int): PromisesNotice {
    if (error is CancellationException || error !is Exception) throw error
    // Do not log exception messages or stack traces: they can include mailbox or reminder data.
    Log.w("Promises", "$operation failed (${error.javaClass.simpleName})")
    return PromisesNotice(resource)
}
