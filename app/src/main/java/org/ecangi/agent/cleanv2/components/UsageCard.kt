package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.UsageLedger
import java.io.File
import java.time.LocalDate
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope

internal fun usageText(today: UsageLedger.Day?, month: UsageLedger.Day, balance: String?): String =
    tr("الاستهلاك اليوم: ") + UsageLedger.line(today) + tr("\nهذا الشهر: ") + UsageLedger.line(month) +
        tr("\nرصيد DeepSeek: ") + (balance ?: "—")

/** What Eagle spent at DeepSeek today and this month, and the account balance on request. */
@Composable
fun UsageCard() {
    val context = LocalContext.current.applicationContext
    val ledger = remember(context) { UsageLedger(File(context.filesDir, "usage.json")) }
    val scope = rememberMainScope()
    var balance by remember { mutableStateOf<String?>(null) }
    Column {
        val counts by produceState<Pair<UsageLedger.Day?, UsageLedger.Day>?>(null) {
            value = offMain {
                val today = LocalDate.now()
                val measured = ledger.measuredDay(today)
                val current = if (measured.complete) measured.day
                    else (measured.day ?: UsageLedger.Day(0, 0, 0, 0)).copy(partial = true)
                val month = ledger.month(today)
                current to if (measured.complete) month else month.copy(partial = true)
            }
        }
        counts?.let { (today, month) -> Text(usageText(today, month, balance), style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = {
            scope.launch {
                balance = offMain { UsageLedger.balance(GroqKeyStore(context, "deepseek").read()) } ?: tr("تعذّر جلب الرصيد")
            }
        }) { Text(tr("تحديث الرصيد")) }
    }
}

/** Pure: one provider's spending line for the owner, from string resources (English base, translated). */
internal fun spendLine(context: android.content.Context, name: String, s: org.ecangi.agent.iaaa.spend.SpendMeter.Status): String {
    val u = org.ecangi.agent.iaaa.spend.SpendMeter::usd
    val line = s.budget?.let { context.getString(org.ecangi.agent.R.string.spend_line_budget, name, u(s.day), u(s.month), u(it)) }
        ?: context.getString(org.ecangi.agent.R.string.spend_line, name, u(s.day), u(s.month))
    return if (s.unknownToday || s.unknownMonth) line + " (" + context.getString(org.ecangi.agent.R.string.spend_unavailable) + ")" else line
}

/** The spend meter per paid provider, and the monthly budget only the owner sets (empty = no limit). */
@Composable
fun SpendCard() {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { org.ecangi.agent.iaaa.spend.SpendMeter.Store(context) }
    Column {
        Text(context.getString(org.ecangi.agent.R.string.spend_title), style = MaterialTheme.typography.titleSmall)
        listOf(org.ecangi.agent.iaaa.spend.SpendMeter.DEEPSEEK to "DeepSeek",
            org.ecangi.agent.iaaa.spend.SpendMeter.COMPOSIO to "Composio",
            org.ecangi.agent.iaaa.spend.SpendMeter.GEMINI to "Gemini",
            org.ecangi.agent.iaaa.spend.SpendMeter.BACKUP to
                context.getString(org.ecangi.agent.R.string.independence_backup))
            .forEach { (id, name) -> budgetRow(store, id, name) }
    }
}

@Composable
private fun budgetRow(store: org.ecangi.agent.iaaa.spend.SpendMeter.Store, id: String, name: String) {
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var status by remember { mutableStateOf<org.ecangi.agent.iaaa.spend.SpendMeter.Status?>(null) }
    var draft by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(id) { status = offMain { store.status(id) } }
    status?.let { Text(spendLine(context, name, it), style = MaterialTheme.typography.bodySmall) }
    OutlinedTextField(value = draft, onValueChange = { draft = it; note = "" }, singleLine = true,
        label = { Text(context.getString(org.ecangi.agent.R.string.spend_budget_hint, name)) })
    TextButton(onClick = {
        scope.launch {
            val (valid, usd) = org.ecangi.agent.iaaa.spend.SpendMeter.parseBudget(draft)
            if (!valid) {
                note = context.getString(org.ecangi.agent.R.string.spend_budget_invalid)
            } else try {
                status = offMain { store.setBudget(id, usd); store.status(id) }
                draft = ""
                note = context.getString(org.ecangi.agent.R.string.spend_budget_saved)
            } catch (_: org.ecangi.agent.iaaa.spend.SpendMeter.BudgetSaveFailed) {
                status = offMain { store.status(id) }
                note = context.getString(org.ecangi.agent.R.string.spend_budget_save_failed)
            }
        }
    }) { Text(context.getString(org.ecangi.agent.R.string.spend_budget_save)) }
    if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall)
}

