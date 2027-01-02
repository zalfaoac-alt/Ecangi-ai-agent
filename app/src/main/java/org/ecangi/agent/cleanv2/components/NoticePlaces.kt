package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.cognitive.Proactive
import org.ecangi.agent.iaaa.notice.NoticeOpen
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.NoticeState
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.overnight.MorningBrief
import org.ecangi.agent.iaaa.overnight.OvernightModule
import org.ecangi.agent.iaaa.promises.CommitmentOpen
import org.ecangi.agent.iaaa.radar.radarScreen
import org.ecangi.agent.iaaa.schedule.ReminderActions
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import java.time.ZoneId
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope

/**
 * Eagle was opened from a commitment alert or a notice: its place waits for the unlocked screen, and it is written
 * down as opened.
 */
internal fun openedFrom(context: Context, intent: Intent?) {
    CommitmentOpen.accept(intent)
    val tap = NoticeOpen.accept(intent) ?: return
    val app = context.applicationContext
    Thread { Notices.closed(app, tap, NoticeState.OPENED) }.start()
}

/** NTF-07: opens the very thing the tapped notice speaks of. Composed only while the app lock is open. */
@Composable
internal fun noticePlaces() {
    val target by NoticeOpen.target.collectAsState()
    val now = target ?: return
    val close = NoticeOpen::taken
    when (now.place) {
        NoticePlace.REMINDER -> reminderDialog(now.about, close)
        NoticePlace.TASK -> LongTasksDialog(now.about, close)
        NoticePlace.RADAR -> radarScreen(close)
        NoticePlace.BACKUP -> recoveryScreen(close)
        NoticePlace.LIBRARY -> libraryScreen(close)
        NoticePlace.WATCH -> watchScreen(now.about, close)
        NoticePlace.FORECAST -> forecastScreen(now.about, close)
        NoticePlace.MORNING -> textDialog(tr("ما ينتظرك اليوم"), tr("لا شيء ينتظرك الآن."), close) {
            Proactive.today(it).joinToString("\n")
        }
        NoticePlace.OVERNIGHT -> textDialog(tr("نتائج عمل الليل"), tr("لا توجد نتائج محفوظة."), close, ::nightBrief)
        NoticePlace.BACKGROUND -> LaunchedEffect(now) { NoticeOpen.showBackground(true); close() }
        NoticePlace.PROMISES -> LaunchedEffect(now) { CommitmentOpen.request(); close() }
        NoticePlace.CHAT, NoticePlace.PREDICTIVE -> LaunchedEffect(now) { close() }
    }
}

private fun nightBrief(context: Context): String {
    val tasks = OvernightModule.tasks(context)
    return OvernightModule.store(context).snapshot().last
        ?.let { MorningBrief.build(it, tasks::get, ZoneId.systemDefault()) }.orEmpty()
}

/** Read afresh when it opens: the notice itself may be hours old. */
@Composable
private fun textDialog(title: String, none: String, onClose: () -> Unit, read: (Context) -> String) {
    val app = LocalContext.current.applicationContext
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        text = offMain { runCatching { read(app) }.getOrElse { tr("تعذّر فتحه الآن") } }
    }
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-notice-text"), title = { Text(title) },
        text = { Text(text?.ifBlank { none }.orEmpty(), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun reminderDialog(id: String, onClose: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var found by remember(id) { mutableStateOf<Result<ScheduleStore.Entry?>?>(null) }
    LaunchedEffect(id) {
        found = offMain { runCatching { ScheduledWorker.store(app).get(id) } }
    }
    val entry = found?.getOrNull()
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-notice-reminder"),
        title = { Text(if (entry?.daily == true) tr("مهمة يومية") else tr("تذكير")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                when {
                    found == null -> Unit
                    found?.isFailure == true -> Text(tr("تعذّر فتحه الآن"))
                    entry == null -> Text(tr("هذا التذكير لم يعد موجوداً."))
                    else -> {
                        Text(entry.text)
                        Text(UpcomingReminders.line(entry), style = MaterialTheme.typography.bodySmall)
                        if (entry.daily && entry.lastResult.isNotBlank()) Text(entry.lastResult)
                        if (entry.offer.isNotEmpty()) FlowRow {
                            ReminderActions.CHOICES.forEach { minutes ->
                                TextButton(onClick = {
                                    scope.launch {
                                        offMain {
                                            runCatching { ReminderActions.snooze(app, id, entry.offer, minutes) }
                                        }
                                        onClose()
                                    }
                                }) { Text(ReminderActions.label(minutes)) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
}
