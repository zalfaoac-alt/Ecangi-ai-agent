package org.ecangi.agent.cleanv2.components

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.watch.Watch
import org.ecangi.agent.iaaa.watch.WatchStore
import org.ecangi.agent.iaaa.watch.WatchWorker

/** Pure: what he reads of one watched subject. */
internal object WatchWords {
    private const val HOUR = 60

    fun pace(minutes: Int): String = when {
        minutes % Watch.DAY == 0 -> (minutes / Watch.DAY).let { if (it == 1) tr("كل يوم") else tr("كل %s أيام", it) }
        minutes % HOUR == 0 -> (minutes / HOUR).let { if (it == 1) tr("كل ساعة") else tr("كل %s ساعات", it) }
        else -> tr("كل %s دقيقة", minutes)
    }

    fun lines(w: Watch): List<String> = listOfNotNull(
        w.known?.words?.let { tr("الحال: %s", it) } ?: tr("لم أره بعد."),
        if (w.tellWhen.isBlank()) tr("أخبرك عند أي تغيّر.") else tr("أخبرك عندما: %s", w.tellWhen),
        pace(w.everyMinutes) + if (w.lookedAt == 0L) "" else " · " + tr("آخر نظرة: %s", Stamp.full(w.lookedAt)),
        if (w.until == 0L) null else tr("حتى: %s", Stamp.full(w.until)),
        if (w.misses == 0) null else tr("لم أستطع رؤيته في آخر %s من النظرات.", w.misses),
        if (w.on) null else tr("متوقف"))

    fun history(w: Watch): String = w.history.asReversed().joinToString("\n") { Stamp.full(it.at) + ": " + it.words }
}

/** Everything Eagle watches for him, with each change since the beginning. [about]: the one a tapped notice speaks of. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun watchScreen(about: String = "", onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var version by remember { mutableStateOf(0) }
    var all by remember { mutableStateOf<Result<List<Watch>>?>(null) }
    var open by remember { mutableStateOf(about) }
    var removing by remember { mutableStateOf<Watch?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(version) {
        all = offMain { runCatching { WatchStore.of(context).all().sortedWith(compareBy({ it.id != about }, { !it.on }, { -it.created })) } }
    }
    fun act(work: (WatchStore) -> Unit) { scope.launch {
        failed = offMain { runCatching { work(WatchStore.of(context)); WatchWorker.plan(context) } }.isFailure; version++ } }
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-watches"), title = { Text(tr("ما يراقبه Eagle لك")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                if (failed || all?.isFailure == true) Text(tr("لم يتم التغيير. حاول مرة أخرى."), Modifier.announced(), color = MaterialTheme.colorScheme.error)
                val rows = all?.getOrNull()
                if (rows?.isEmpty() == true) Text(tr("لا شيء الآن. قل له مثلاً: راقب سعر الذهب وأخبرني إذا تغيّر."))
                rows?.forEach { w ->
                    Column {
                        Text(w.subject, style = MaterialTheme.typography.titleSmall)
                        WatchWords.lines(w).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        if (open == w.id && w.history.size > 1) Text(WatchWords.history(w), style = MaterialTheme.typography.bodySmall)
                        FlowRow {
                            if (w.on) {
                                TextButton(onClick = { act { s -> s.update(w.id) { it.copy(nextAt = 0) } } }) { Text(tr("انظر الآن")) }
                                TextButton(onClick = { act { it.turn(w.id, false, System.currentTimeMillis()) } }) { Text(tr("أوقف")) }
                            } else TextButton(onClick = { act { it.turn(w.id, true, System.currentTimeMillis()) } }) { Text(tr("تابع المراقبة")) }
                            if (w.history.size > 1) TextButton(onClick = { open = if (open == w.id) "" else w.id }) { Text(tr("كل التغيّرات (%s)", w.history.size - 1)) }
                            TextButton(onClick = { removing = w }) { Text(tr("حذف")) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } },
        dismissButton = { TextButton(onClick = { version++ }) { Text(tr("تحديث")) } })
    removing?.let { w -> AlertDialog(onDismissRequest = { removing = null }, title = { Text(tr("حذف نهائي")) },
        text = { Text(w.subject + "\n\n" + tr("لا يمكن التراجع عن ذلك.")) },
        confirmButton = { TextButton(onClick = { removing = null; act { it.remove(w.id) } }) { Text(tr("احذف نهائيًا"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { removing = null }) { Text(tr("إلغاء")) } }) }
}
