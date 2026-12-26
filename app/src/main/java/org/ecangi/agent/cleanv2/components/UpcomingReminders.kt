package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.iaaa.schedule.Recurrence
import org.ecangi.agent.iaaa.schedule.ReminderActions
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import java.time.LocalDateTime
import java.time.ZoneId

/** What will ring, soonest first: he can put it off or cancel it without asking Eagle in the chat. */
internal object UpcomingReminders {
    private fun due(e: ScheduleStore.Entry, now: LocalDateTime): LocalDateTime? =
        ScheduledWorker.alarmInstant(e, now, ZoneId.systemDefault())?.atZone(ZoneId.systemDefault())?.toLocalDateTime()

    /** Pure: the waiting ones, and those in [kept] that he has just cancelled and may take back. */
    fun list(
        all: List<ScheduleStore.Entry>, now: LocalDateTime, kept: Set<String> = emptySet()
    ): List<ScheduleStore.Entry> =
        all.filter { it.runnable || it.id in kept }
            .sortedBy { due(it.copy(enabled = true), now) ?: LocalDateTime.MAX }

    /** Pure: when it rings next, and its rule if it repeats. */
    fun line(e: ScheduleStore.Entry, now: LocalDateTime = LocalDateTime.now()): String {
        val at = due(e.copy(enabled = true), now)?.format(Formats.formatter("EEE, MMM d, uuuu, h:mm a")).orEmpty()
        val rule = when {
            e.daily -> tr("مهمة يومية")
            e.repeat.isNotEmpty() -> Recurrence.words(e.repeat)
            else -> ""
        }
        return listOf(at, rule).filter { it.isNotEmpty() }.joinToString(" · ")
    }
}

@Composable
internal fun upcomingReminders() {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<ScheduleStore.Entry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var cancelled by remember { mutableStateOf(emptySet<String>()) }
    suspend fun read() {
        val all = withContext(Dispatchers.IO) { runCatching { ScheduledWorker.store(app).all() } }
        failed = all.isFailure
        rows = UpcomingReminders.list(all.getOrDefault(emptyList()), LocalDateTime.now(), cancelled)
    }
    fun act(change: (Context) -> Unit) {
        scope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { change(app) } }
            read()
            if (done.isFailure) failed = true
        }
    }
    LaunchedEffect(Unit) { read() }
    if (failed) Text(tr("تعذّر فتح التذكيرات الآن"), color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
    if (!failed && rows?.isEmpty() == true) Text(tr("لا تذكيرات قادمة."), style = MaterialTheme.typography.bodyMedium)
    rows.orEmpty().forEach { e ->
        val postpone = { minutes: Int -> act { ReminderActions.postpone(it, e.id, minutes) } }
        upcomingRow(e, e.id in cancelled, postpone) { on ->
            cancelled = if (on) cancelled - e.id else cancelled + e.id
            act { ReminderActions.turn(it, e.id, on) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun upcomingRow(
    e: ScheduleStore.Entry, cancelled: Boolean, onPostpone: (Int) -> Unit, onTurn: (Boolean) -> Unit
) {
    var choosing by remember(e.id) { mutableStateOf(false) }
    Column(Modifier.testTag("eagle-upcoming-reminder")) {
        Text(e.text, style = MaterialTheme.typography.bodyMedium)
        Text(if (cancelled) tr("أُلغي") else UpcomingReminders.line(e), style = MaterialTheme.typography.bodySmall)
        FlowRow {
            if (cancelled) TextButton(onClick = { onTurn(true) }) { Text(tr("تراجع عن الإلغاء")) }
            else {
                if (!e.daily) TextButton(onClick = { choosing = !choosing }) { Text(tr("تأجيل")) }
                TextButton(onClick = { onTurn(false) }) { Text(tr("إلغاء")) }
            }
            if (choosing && !cancelled) ReminderActions.CHOICES.forEach { minutes ->
                TextButton(onClick = { choosing = false; onPostpone(minutes) }) { Text(ReminderActions.later(minutes)) }
            }
        }
    }
}
