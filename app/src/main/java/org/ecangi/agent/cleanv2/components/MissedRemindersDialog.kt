package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.notice.NoticeWords
import org.ecangi.agent.iaaa.schedule.DailyCatchUp
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker

/** Pure: the dialog text for reminders that could not be shown. */
fun missedText(entries: List<ScheduleStore.Entry>) =
    entries.map { it.missedView() }.partition { it.lastStatus == DailyCatchUp.LOST }.let { (late, blocked) ->
        listOf(tr("تذكيرات لم تظهر لأن إشعارات Eagle مغلقة أو محجوبة:\n") to blocked,
            tr("مهام يومية لم تُنفّذ لأن الهاتف كان مطفأً أو إيجل موقوفاً في موعدها:\n") to late)
            .filter { it.second.isNotEmpty() }
            .joinToString("\n\n") { (head, list) ->
                head + list.joinToString("\n") { ScheduledWorker.missedLine(plain(it)) + if (it.missedCount > 1) "\n" + tr("عدد المرات التي فاتتك: %s", it.missedCount) else "" }
            }
    }

/** Why a reminder did not show, in words; the answer of a daily task stays as it is. */
private fun plain(e: ScheduleStore.Entry) =
    if (e.daily || e.lastResult.isBlank()) e else e.copy(lastResult = NoticeWords.reason(e.lastResult))

/**
 * Reminders that could not be shown stay here every time Eagle opens until he presses «اطّلعت عليها»
 * (closing the dialog any other way keeps them for next time). Nothing is lost silently.
 */
@Composable
fun MissedRemindersDialog() {
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var entries by remember { mutableStateOf(emptyList<ScheduleStore.Entry>()) }
    var hidden by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entries = offMain { runCatching { ScheduledWorker.missed(context) }.getOrDefault(emptyList()) } }
    if (entries.isEmpty() || hidden) return
    AlertDialog(onDismissRequest = { hidden = true },   // kept: shown again next time
        title = { Text(tr("تذكيرات فاتتك")) },
        text = { Text(missedText(entries), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = {
            val seen = entries; entries = emptyList()
            // Not saved, it would only come back next time: shown again now, so that he is not told it is done.
            scope.launch { if (offMain { runCatching { ScheduledWorker.acknowledge(context, seen) } }.isFailure) entries = seen }
        }) { Text(tr("اطّلعت عليها")) } },
        dismissButton = { TextButton(onClick = { hidden = true }) { Text(tr("لاحقاً")) } })
}
