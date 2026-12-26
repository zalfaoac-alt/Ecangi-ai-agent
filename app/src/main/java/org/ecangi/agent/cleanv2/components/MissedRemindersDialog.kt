package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker

/** Pure: the dialog text for reminders that could not be shown. */
fun missedText(entries: List<ScheduleStore.Entry>) =
    tr("تذكيرات لم تظهر لأن إشعارات Eagle مغلقة أو محجوبة:\n") + entries.joinToString("\n") { ScheduledWorker.missedLine(it) }

/**
 * Reminders that could not be shown stay here every time Eagle opens until he presses «اطّلعت عليها»
 * (closing the dialog any other way keeps them for next time). Nothing is lost silently.
 */
@Composable
fun MissedRemindersDialog() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<ScheduleStore.Entry>()) }
    var hidden by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entries = withContext(Dispatchers.IO) { ScheduledWorker.missed(context) } }
    if (entries.isEmpty() || hidden) return
    AlertDialog(onDismissRequest = { hidden = true },   // kept: shown again next time
        title = { Text(tr("تذكيرات فاتتك")) },
        text = { Text(missedText(entries), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = {
            val ids = entries.map { it.id }; entries = emptyList()
            scope.launch(Dispatchers.IO) { ScheduledWorker.acknowledge(context, ids) }
        }) { Text(tr("اطّلعت عليها")) } },
        dismissButton = { TextButton(onClick = { hidden = true }) { Text(tr("لاحقاً")) } })
}
