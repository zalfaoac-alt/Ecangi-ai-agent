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
import org.ecangi.agent.iaaa.foresight.Forecast
import org.ecangi.agent.iaaa.foresight.ForecastMind
import org.ecangi.agent.iaaa.foresight.ForecastScore
import org.ecangi.agent.iaaa.foresight.ForecastStore
import org.ecangi.agent.iaaa.foresight.ForecastWorker

/** Pure: what he reads of a forecast and of how good they were. */
internal object ForecastWords {
    fun lines(f: Forecast): List<String> = listOfNotNull(
        tr("الاحتمال: %s%، قيل في %s", ForecastScore.percent(f.chance), Stamp.full(f.said)),
        if (f.estimates.size in 1 until ForecastMind.VIEWS) tr("بُني على %s من %s آراء فقط؛ الباقي لم يصل.", f.estimates.size, ForecastMind.VIEWS) else null,
        f.earlier.lastOrNull()?.let { tr("كان قبلها: %s%", ForecastScore.percent(it.chance)) },
        tr("يُحسم في: %s", Stamp.full(f.due)),
        f.reasonsFor.firstOrNull()?.let { tr("معه: %s", it) }, f.reasonsAgainst.firstOrNull()?.let { tr("ضده: %s", it) },
        f.wouldChange.ifEmpty { null }?.let { tr("يغيّر رأيي: %s", it) },
        when (f.end) {
            Forecast.End.OPEN -> null
            Forecast.End.YES -> tr("حدث.") + " " + f.proof
            Forecast.End.NO -> tr("لم يحدث.") + " " + f.proof
            Forecast.End.UNCLEAR -> tr("لم أجد ما يثبت النتيجة.")
        })

    fun score(s: ForecastScore): String =
        if (!s.known) tr("لا أعرف دقتي بعد: حُسم %s توقعات، وأحتاج إلى %s.", s.decided, ForecastScore.ENOUGH)
        else tr("الخطأ في %s توقعات محسومة: %s. الأقل أدق، ومن يقول دائماً خمسين بالمئة يأخذ 0.25.", s.decided, String.format(java.util.Locale.ROOT, "%.2f", s.miss)) +
            s.bands.joinToString("") { "\n" + tr("حين قلتُ نحو %s%، حدث %s% منها.", it.saidPercent, it.happenedPercent) }
}

/** Every forecast, open and decided. He may say how one ended, or remove it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun forecastScreen(about: String = "", onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var version by remember { mutableStateOf(0) }
    var all by remember { mutableStateOf<Result<List<Forecast>>?>(null) }
    var removing by remember { mutableStateOf<Forecast?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(version) {
        all = offMain { runCatching { ForecastStore.of(context).all().sortedWith(compareBy({ it.id != about }, { it.end != Forecast.End.OPEN }, { it.due })) } }
    }
    fun act(work: (ForecastStore) -> Unit) { scope.launch {
        failed = offMain { runCatching { work(ForecastStore.of(context)); ForecastWorker.plan(context) } }.isFailure; version++ } }
    val his = tr("أنت قلت ذلك.")
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-forecasts"), title = { Text(tr("توقعات Eagle")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                if (failed || all?.isFailure == true) Text(tr("لم يتم التغيير. حاول مرة أخرى."), Modifier.announced(), color = MaterialTheme.colorScheme.error)
                val rows = all?.getOrNull()
                if (rows?.isEmpty() == true) Text(tr("لا توقعات بعد. اسأله مثلاً: كم احتمال أن يرتفع سعر البنزين هذا الشهر؟"))
                else if (rows != null) Text(ForecastWords.score(ForecastScore.of(rows)))
                rows?.forEach { f ->
                    Column {
                        Text(f.question, style = MaterialTheme.typography.titleSmall)
                        ForecastWords.lines(f).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        FlowRow {
                            if (!f.decided) {
                                TextButton(onClick = { act { s -> s.update(f.id) { it.settled(true, his, System.currentTimeMillis()) } } }) { Text(tr("حدث")) }
                                TextButton(onClick = { act { s -> s.update(f.id) { it.settled(false, his, System.currentTimeMillis()) } } }) { Text(tr("لم يحدث")) }
                            }
                            TextButton(onClick = { removing = f }) { Text(tr("حذف")) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } },
        dismissButton = { TextButton(onClick = { version++ }) { Text(tr("تحديث")) } })
    removing?.let { f -> AlertDialog(onDismissRequest = { removing = null }, title = { Text(tr("حذف نهائي")) },
        text = { Text(f.question + "\n\n" + tr("لا يمكن التراجع عن ذلك.")) },
        confirmButton = { TextButton(onClick = { removing = null; act { it.remove(f.id) } }) { Text(tr("احذف نهائيًا"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { removing = null }) { Text(tr("إلغاء")) } }) }
}
