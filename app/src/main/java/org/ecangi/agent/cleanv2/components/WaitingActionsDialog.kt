package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.cleanv2.AppPreviews
import org.ecangi.agent.iaaa.waiting.WaitingActions
import org.ecangi.agent.iaaa.waiting.WaitingRun
import org.json.JSONObject

/** How an act he said yes to ended, in one line. */
internal fun waitingOutcome(record: ToolExecutionRecord?): String = when {
    record == null -> tr("لم يعد هذا الفعل موجوداً في القائمة.")
    record.success -> tr("تم")
    record.output == "STOPPED_BY_OWNER" -> tr("Eagle موقوف الآن. أعد تشغيله ثم وافق من جديد.")
    else -> tr("لم ينجح")
}

/** What work done in his absence prepared and left for his yes. It comes back at every opening until he decides. */
@Composable
internal fun waitingActionsDialog(context: Context, memory: SovereignMemory, approvals: SessionToolApproval) {
    val scope = rememberMainScope()
    val store = remember(context) { WaitingActions.of(context) }
    var items by remember { mutableStateOf<List<WaitingActions.Item>>(emptyList()) }
    var hidden by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    suspend fun reload() { items = offMain { runCatching { store.all() } }.getOrElse {
        said = tr("تعذّرت قراءة ما ينتظر موافقتك."); emptyList() } }
    LaunchedEffect(store) { reload() }
    // While a tool shows a card of its own (an account, a message), that card is the only one in front of him.
    if (hidden || running || items.isEmpty() && said == null) return
    AlertDialog(
        onDismissRequest = { hidden = true },
        title = { Text(tr("ينتظر موافقتك")) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()).testTag("waiting-actions")) {
                said?.let { Text(it, Modifier.announced(), color = MaterialTheme.colorScheme.error) }
                items.forEach { item ->
                    waitingItem(item, context, yes = {
                        running = true
                        scope.launch {
                            said = runCatching { waitingOutcome(
                                offMain { WaitingRun.forApp(context, memory, approvals).run(item.id) }) }
                                .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else
                                    tr("لم ينجح") }
                            running = false; reload()
                        }
                    }, no = { scope.launch { offMain { runCatching { store.take(item.id) } }; reload() } })
                }
            }
        },
        confirmButton = { TextButton(onClick = { hidden = true }) { Text(tr("لاحقاً")) } }
    )
}

@Composable
private fun waitingItem(item: WaitingActions.Item, context: Context, yes: () -> Unit, no: () -> Unit) {
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    val arguments = remember(item.id) { runCatching { JSONObject(item.arguments) }.getOrDefault(JSONObject()) }
    val request = remember(item.id) { SessionToolApproval.describe(NativeToolCall(item.id, item.tool, item.arguments),
        arguments,
        preview = AppPreviews.of(item.tool, context)) }
    Text(approvalTitleIn(item.tool, arabic), style = MaterialTheme.typography.titleSmall)
    Text(org.ecangi.agent.iaaa.diag.Stamp.full(item.at) + " · «${item.said.take(MOST_WORDS)}»", style =
        MaterialTheme.typography.bodySmall)
    ActionLogWords.after(item.after)?.let { Text(it, Modifier.announced(), color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall) }
    approvalPreviewText(request, arabic)
    Row {
        TextButton(onClick = yes) { Text(tr("نفّذ")) }
        TextButton(onClick = no) { Text(tr("لا تنفّذه")) }
    }
    Spacer(Modifier.height(8.dp))
}

private const val MOST_WORDS = 160
