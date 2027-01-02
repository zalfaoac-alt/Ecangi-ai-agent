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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.meaning.MeaningMemory

/** How far the search by meaning is: what he reads, and what he may do. */
internal data class MeaningState(val on: Boolean, val here: Long, val total: Long, val learnt: Int,
    val anyNetwork: Boolean) {
    val ready: Boolean get() = here >= total
    fun words(): String = when {
        !on -> tr("البحث بالمعنى متوقف. حين يعمل يجد «دخلي الشهري» إن سألت عن «راتبي». يحتاج إلى تنزيل %s ميغابايت مرة واحدة، ثم يعمل داخل الهاتف بلا إنترنت.", total / MB)
        !ready && anyNetwork -> tr("يُنزَّل نموذج البحث بالمعنى: %s من %s ميغابايت.", here / MB, total / MB)
        !ready -> tr("يُنزَّل نموذج البحث بالمعنى على الواي فاي: %s من %s ميغابايت.", here / MB, total / MB)
        else -> tr("البحث بالمعنى يعمل داخل الهاتف. فهم %s نصاً من ذاكرتك.", learnt)
    }

    companion object {
        private const val MB = 1_000_000L
        fun read(context: Context): MeaningState = MeaningMemory.files(context).let { f ->
            MeaningState(MeaningMemory.isOn(context), if (f.ready) f.total else f.here.coerceAtMost(f.total - 1),
                f.total, MeaningMemory.current?.index?.size() ?: 0,
                MeaningMemory.anyNetwork(context)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun meaningRow(context: Context) {
    val scope = rememberMainScope()
    var state by remember { mutableStateOf<MeaningState?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { state = offMain { MeaningState.read(context) }; delay(EVERY) } }
    fun choose(on: Boolean, any: Boolean = false) { scope.launch {
        failed = offMain { runCatching { MeaningMemory.choose(context, on, any) } }.isFailure
            state = offMain { MeaningState.read(context) } } }
    val now = state ?: return
    Column(Modifier.testTag("eagle-meaning")) {
        Text(now.words(), style = MaterialTheme.typography.bodyMedium)
        if (failed) Text(tr("لم يتم التغيير. حاول مرة أخرى."), Modifier.announced(), color =
            MaterialTheme.colorScheme.error)
        FlowRow {
            if (!now.on) TextButton(onClick = { choose(true) }) { Text(tr("شغّل البحث بالمعنى")) }
            if (now.on && !now.ready && !now.anyNetwork) TextButton(onClick = { choose(true, any = true) }) {
                Text(tr("نزّله على بيانات الهاتف أيضاً")) }
            if (now.on) TextButton(onClick = { choose(false) }) { Text(tr("أوقفه وأزل النموذج")) }
        }
    }
}

private const val EVERY = 3_000L
