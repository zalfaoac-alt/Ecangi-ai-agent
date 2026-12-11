package org.ecangi.agent.cleanv2.components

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

internal fun usageText(today: UsageLedger.Day?, month: UsageLedger.Day, balance: String?, arabic: Boolean = false): String {
    fun copy(ar: String, en: String) = if (arabic) ar else en
    return copy("الاستهلاك اليوم: ", "الاستهلاك اليوم / Today: ") + UsageLedger.line(today, arabic) +
        copy("\nهذا الشهر: ", "\nهذا الشهر / Month: ") + UsageLedger.line(month, arabic) +
        copy("\nرصيد DeepSeek: ", "\nرصيد DeepSeek / Balance: ") + (balance ?: "—")
}

/** What Eagle spent at DeepSeek today and this month, and the account balance on request. */
@Composable
fun UsageCard() {
    val context = LocalContext.current.applicationContext
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    val ledger = remember(context) { UsageLedger(File(context.filesDir, "usage.json")) }
    val scope = rememberCoroutineScope()
    var balance by remember { mutableStateOf<String?>(null) }
    Column {
        val counts by produceState<Pair<UsageLedger.Day?, UsageLedger.Day>?>(null) {
            value = withContext(Dispatchers.IO) { ledger.day(LocalDate.now()) to ledger.month(LocalDate.now()) }
        }
        counts?.let { (today, month) -> Text(usageText(today, month, balance, arabic), style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = {
            scope.launch {
                balance = withContext(Dispatchers.IO) { UsageLedger.balance(GroqKeyStore(context, "deepseek").read()) } ?: if (arabic) "تعذّر جلب الرصيد" else "تعذّر / unavailable"
            }
        }) { Text(if (arabic) "تحديث الرصيد" else "تحديث الرصيد / Check balance") }
    }
}
