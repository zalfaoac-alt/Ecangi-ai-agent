package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.ActionTitles
import org.ecangi.agent.iaaa.actions.ActionEntry
import org.ecangi.agent.iaaa.actions.ActionLog
import org.ecangi.agent.iaaa.actions.ActionUndo
import org.ecangi.agent.iaaa.actions.UndoWays
import org.ecangi.agent.iaaa.diag.Stamp

/** The words of the record of actions: what, where, on whose word, and how it ended. */
internal object ActionLogWords {
    fun title(e: ActionEntry, language: String): String {
        val where = listOf(e.target, e.account).filter { it.isNotBlank() }.joinToString(" · ")
        val what = ActionTitles.of(e.tool, language)
            ?: if (e.reads) tr("قراءة") else if (e.target.isNotBlank()) tr("فعل في تطبيق مرتبط") else tr("إجراء آخر")
        return if (where.isEmpty()) what else "$what · $where"
    }

    fun source(s: ActionEntry.Source) = when (s) {
        ActionEntry.Source.HIS_APPROVAL -> tr("بموافقتك على البطاقة")
        ActionEntry.Source.HIS_MESSAGE -> tr("بطلبك في المحادثة")
        ActionEntry.Source.HIS_TASK -> tr("ضمن مهمة وافقت عليها")
        ActionEntry.Source.WITHOUT_HIM -> tr("في عمل مجدول من دون حضورك")
    }

    fun end(e: ActionEntry.End) = when (e) {
        ActionEntry.End.VERIFIED -> tr("تم، وتحققت من النتيجة")
        ActionEntry.End.DONE -> tr("تم")
        ActionEntry.End.PARTLY -> tr("تم جزء منه")
        ActionEntry.End.UNKNOWN -> tr("النتيجة غير مؤكدة")
        ActionEntry.End.FAILED -> tr("لم ينجح")
        ActionEntry.End.REFUSED_BY_HIM -> tr("لم توافق عليه، فلم يُنفّذ")
        ActionEntry.End.NOT_ALLOWED -> tr("منعته قواعد الأمان")
        ActionEntry.End.STOPPED -> tr("أوقفته قبل أن ينتهي")
    }

    /** Shorter than a second is not worth a word. */
    fun took(millis: Long): String? =
        TimeUnit.MILLISECONDS.toSeconds(millis).takeIf { it > 0 }?.let { tr("استغرق %s ث", it) }

    fun undo(o: ActionUndo.Outcome) = when (o) {
        ActionUndo.Outcome.UNDONE -> tr("تم التراجع عنه")
        ActionUndo.Outcome.TOO_LATE -> tr("فات وقت التراجع: حدث أو بدأ أو تغيّر بعد ذلك. لم يُمسّ شيء.")
        ActionUndo.Outcome.FAILED -> tr("لم أستطع التأكد من التراجع. راجع الأمر بنفسك.")
        ActionUndo.Outcome.NOT_POSSIBLE -> tr("لا يستطيع Eagle التراجع عن هذا الفعل.")
        ActionUndo.Outcome.NOTHING -> tr("لا فعل يمكن التراجع عنه.")
    }

    fun details(e: ActionEntry): String = listOfNotNull(Stamp.full(e.at), source(e.source), end(e.end), took(e.millis),
        e.undone.takeIf { it > 0 }?.let { undo(ActionUndo.Outcome.UNDONE) + " " + Stamp.full(it) })
        .joinToString(" · ")
}

@Composable
internal fun actionLogView(log: ActionLog? = ActionLog.current) {
    val context = LocalContext.current
    val language = AppLanguage.current(context)
    val undo = remember(log) { UndoWays.forApp(context) }
    val scope = rememberCoroutineScope()
    var changes by remember { mutableStateOf(0) }
    var said by remember { mutableStateOf<Pair<ActionEntry, ActionUndo.Outcome>?>(null) }
    var read by remember(log) { mutableStateOf<Result<List<ActionEntry>>?>(null) }
    LaunchedEffect(log, changes) {
        read = withContext(Dispatchers.IO) { runCatching { log?.all().orEmpty() } }
    }
    val entries = read ?: return
    Column(Modifier.testTag("action-log")) {
        entries.fold({ list ->
            if (list.isEmpty()) Text(tr("لا أفعال مسجّلة بعد."))
            list.forEach { e ->
                Text(ActionLogWords.title(e, language), Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodyMedium)
                Text(ActionLogWords.details(e), style = MaterialTheme.typography.bodySmall)
                if (undo.possible(e)) TextButton({
                    scope.launch {
                        said = e to withContext(Dispatchers.IO) { runCatching { undo.undo(e) }.getOrDefault(ActionUndo.Outcome.FAILED) }
                        changes++
                    }
                }, Modifier.testTag("action-undo")) { Text(tr("تراجع عن هذا الفعل")) }
                said?.takeIf { it.first.same(e) && it.second != ActionUndo.Outcome.UNDONE }?.let { (_, outcome) ->
                    Text(ActionLogWords.undo(outcome), Modifier.announced(), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }, { Text(tr("تعذّرت قراءة سجل الأفعال الآن."), color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) })
    }
}
