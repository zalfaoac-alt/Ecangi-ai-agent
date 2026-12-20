package org.ecangi.agent.cleanv2.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseScan
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.schedule.ScheduleReceipt
import org.ecangi.agent.iaaa.schedule.ScheduleTools
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class PromisesNotice(val resource: Int, val count: Int? = null)

internal object PromisesPresentation {
    val beirut: ZoneId = ZoneId.of("Asia/Beirut")
    private val englishDate = DateTimeFormatter.ofPattern("EEE dd MMM uuuu", Locale.ENGLISH)

    fun date(date: LocalDate): String = date.format(englishDate)

    fun open(records: List<PromiseRecord>, kind: PromiseKind): List<PromiseRecord> = records
        .filter { it.status == PromiseStatus.OPEN && it.kind == kind }
        .sortedWith(compareBy(nullsLast()) { it.due })

    fun mailUrl(threadId: String): String? = threadId.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,128}")) }
        ?.let { "https://mail.google.com/mail/#all/$it" }

    fun scanNotice(count: Int?, notConnected: Boolean, partial: Boolean = false): PromisesNotice = when {
        notConnected -> PromisesNotice(R.string.promises_not_connected)
        count == null || count < 0 -> PromisesNotice(R.string.promises_scan_failed)
        partial -> PromisesNotice(R.string.promises_scan_partial, count)
        else -> PromisesNotice(R.string.promises_scan_done, count)
    }

    fun reminderMinute(at: LocalDateTime, deviceZone: ZoneId): LocalDateTime? {
        val beirutOffset = beirut.rules.getValidOffsets(at).singleOrNull() ?: return null
        val deviceTime = at.atOffset(beirutOffset).atZoneSameInstant(deviceZone)
        return deviceTime.toLocalDateTime().takeIf { deviceZone.rules.getValidOffsets(it).size == 1 }
    }

}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PromisesScreen(approvals: SessionToolApproval, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { PromiseStore(context.filesDir) }
    var records by remember { mutableStateOf(emptyList<PromiseRecord>()) }
    var notice by remember { mutableStateOf<PromisesNotice?>(null) }
    var busy by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    val stopped = rememberServiceStopped()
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
    fun scan() {
        if (busy || stopped) return
        busy = true
        notice = null
        scope.launch {
            try {
                val scan = withContext(Dispatchers.IO) {
                    ScreenPolicy.stoppable { PromiseScan.run(context.applicationContext, approvals) }
                }
                refresh()
                notice = PromisesPresentation.scanNotice(scan.added, false, scan.partial)
            } catch (error: CancellationException) {
                currentCoroutineContext().ensureActive()
                notice = PromisesNotice(R.string.promises_scan_stopped)
            } catch (_: PromiseScan.NotConnected) {
                notice = PromisesPresentation.scanNotice(null, true)
            } catch (_: Exception) {
                notice = PromisesPresentation.scanNotice(null, false)
            } finally { busy = false }
        }
    }
    fun reminder(record: PromiseRecord) {
        if (busy || stopped) return
        val today = LocalDate.now(PromisesPresentation.beirut)
        val initial = record.due?.takeIf { it >= today } ?: today
        DatePickerDialog(context, { _, year, month, day ->
            TimePickerDialog(context, { _, hour, minute ->
                val chosen = LocalDate.of(year, month + 1, day).atTime(hour, minute)
                val deviceMinute = PromisesPresentation.reminderMinute(chosen, ZoneId.systemDefault())
                if (deviceMinute == null || !deviceMinute.isAfter(LocalDateTime.now())) {
                    notice = PromisesNotice(R.string.promises_reminder_invalid)
                } else if (!busy) {
                    busy = true
                    notice = null
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO + PhoneIntents.Owner("Promises reminder button")) {
                                ScreenPolicy.stoppable {
                                    val tool = ScheduleTools(context.applicationContext).all
                                        .single { it.definition.name == "remind_at" }
                                    JSONObject(tool.execute(JSONObject().put("when", deviceMinute.toString())
                                        .put("text", record.what)))
                                }
                            }
                            val registered = result.optString("alarm_registration")
                            notice = PromisesNotice(when {
                                ScheduleReceipt.recordedReminder(result) == null ||
                                    registered !in setOf("exact", "inexact") -> R.string.promises_reminder_unconfirmed
                                result.has("notification_block_reason") -> R.string.promises_reminder_notifications
                                registered == "inexact" -> R.string.promises_reminder_late
                                else -> R.string.promises_reminder_saved
                            })
                        } catch (error: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            notice = PromisesNotice(R.string.promises_reminder_unconfirmed)
                        } catch (_: Exception) {
                            notice = PromisesNotice(R.string.promises_reminder_unconfirmed)
                        } finally { busy = false }
                    }
                }
            }, 9, 0, false).apply {
                setTitle(context.getString(R.string.promises_reminder_time))
                show()
            }
        }, initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
            setTitle(context.getString(R.string.promises_reminder_time))
            show()
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("promises-screen")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.promises_title), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onClose) { Text(stringResource(R.string.promises_close)) }
                }
                Button(onClick = ::scan, enabled = !busy && !stopped, modifier = Modifier.testTag("promises-scan")) {
                    Text(stringResource(R.string.promises_scan))
                }
                Text(stringResource(R.string.promises_scan_scope))
                notice?.let {
                    Text(if (it.count == null) stringResource(it.resource) else stringResource(it.resource, it.count),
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
                        val rows = PromisesPresentation.open(records, kind)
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
