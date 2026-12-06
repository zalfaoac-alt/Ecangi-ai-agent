package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.offMain

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.UsageLedger
import java.io.File
import java.time.LocalDate

internal fun usageText(today: UsageLedger.Day?, month: UsageLedger.Day, balance: String?): String =
    "الاستهلاك اليوم / Today: " + UsageLedger.line(today) + "\nهذا الشهر / Month: " + UsageLedger.line(month) +
        "\nرصيد DeepSeek / Balance: " + (balance ?: "—")

/** What Eagle spent at DeepSeek today and this month, and the account balance on request. */
@Composable
fun UsageCard() {
    val context = LocalContext.current.applicationContext
    val ledger = remember(context) { UsageLedger(File(context.filesDir, "usage.json")) }
    val scope = rememberCoroutineScope()
    var balance by remember { mutableStateOf<String?>(null) }
    Column {
        val counts by produceState<Pair<UsageLedger.Day?, UsageLedger.Day>?>(null) {
            value = offMain { ledger.day(LocalDate.now()) to ledger.month(LocalDate.now()) }
        }
        counts?.let { (today, month) -> Text(usageText(today, month, balance), style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = {
            scope.launch {
                balance = offMain { UsageLedger.balance(GroqKeyStore(context, "deepseek").read()) } ?: "تعذّر / unavailable"
            }
        }) { Text("تحديث الرصيد / Check balance") }
    }
}
