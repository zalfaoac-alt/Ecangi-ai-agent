package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.progress.WorkLog
import org.ecangi.agent.iaaa.progress.WorkOrders

private const val LOOK_MS = 2000L

/** Pure: "stopped" is said only when it was really written down. */
internal fun stopAnswer(stopped: Boolean): String = if (stopped) tr("أوقفتُ العمل.") else
    tr("تعذّر الإيقاف. أعد المحاولة.")

/** Under the message that says where the work has got to: go on, another direction, what you have, stop. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun workButtons(taskId: String) {
    val app = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var running by remember(taskId) { mutableStateOf(false) }
    var asked by rememberSaveable(taskId) { mutableStateOf(false) }
    var answer by rememberSaveable(taskId) { mutableStateOf("") }
    LaunchedEffect(taskId) {
        while (true) {
            running = offMain { runCatching { WorkOrders.running(BackgroundTaskController(app).get(taskId)) }
                .getOrDefault(false) }
            delay(LOOK_MS)
        }
    }
    fun order(wish: WorkLog.Wish, words: String = "") = scope.launch {
        answer = WorkOrders.words(offMain { if (wish == WorkLog.Wish.CHANGE) WorkOrders.change(app, taskId, words)
            else WorkOrders.finish(app, taskId) }, wish)
    }
    Column(Modifier.testTag("eagle-work-buttons")) {
        if (answer.isNotEmpty()) Text(answer, Modifier.announced(), style = MaterialTheme.typography.bodyMedium)
        if (running) FlowRow {
            TextButton(onClick = { answer = tr("أكمل العمل كما هو.") }) { Text(tr("أكمل")) }
            TextButton(onClick = { asked = true }) { Text(tr("غيّر الاتجاه")) }
            TextButton(onClick = { order(WorkLog.Wish.FINISH) }) { Text(tr("أعطني ما لديك")) }
            TextButton(onClick = { scope.launch {
                answer = stopAnswer(offMain { attempted { BackgroundTaskController(app).stop(taskId) } })
            } }) { Text(tr("أوقف")) }
        }
    }
    if (asked) directionDialog(onClose = { asked = false }) { words -> asked = false
        order(WorkLog.Wish.CHANGE, words) }
}

@Composable
private fun directionDialog(onClose: () -> Unit, onWords: (String) -> Unit) {
    var words by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(tr("غيّر الاتجاه")) },
        text = { OutlinedTextField(words, { words = it }, label = { Text(tr("ماذا تريد بدلاً من ذلك؟")) },
            modifier = Modifier.testTag("eagle-work-direction")) },
        confirmButton = { TextButton(onClick = { onWords(words) }, enabled = words.isNotBlank(),
            modifier = Modifier.why(WhyNot.first(words.isBlank() to tr("اكتب ما تريد أولاً")))) { Text(tr("أرسل")) } },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("إلغاء")) } })
}
