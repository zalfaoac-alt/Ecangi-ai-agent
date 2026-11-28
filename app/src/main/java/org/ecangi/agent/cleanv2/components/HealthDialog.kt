package org.ecangi.agent.cleanv2.components

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.diag.AuditRunner
import org.ecangi.agent.iaaa.diag.ComprehensiveAudit
import org.ecangi.agent.iaaa.diag.Diagnostics
import org.ecangi.agent.iaaa.diag.HealthReport
import org.ecangi.agent.iaaa.diag.Incident

/** Phase 5A: Eagle's own health — what it found, the evidence, what it cannot see; shared only when he taps it. */
@Composable
fun HealthDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    var incidents by remember { mutableStateOf(emptyList<Incident>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var audit by remember { mutableStateOf<AuditRunner.Report?>(null) }
    var savedAudit by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        savedAudit = withContext(Dispatchers.IO) { ComprehensiveAudit.lastReport(app) }
        incidents = withContext(Dispatchers.IO) { runCatching { Diagnostics.store(app).all() } }
            .onFailure { problem = "تعذّر فتح سجل الصحة الآن (لم يتغيّر شيء)." }.getOrDefault(incidents)
    }
    LaunchedEffect(Unit) { load() }
    val last = Diagnostics.lastCheck(app)
    val overall = HealthReport.overall(incidents, last, System.currentTimeMillis(), Diagnostics.exitCoverage())

    fun share(markdown: Boolean) {
        val text = if (markdown) ((audit?.let { ComprehensiveAudit.text(it) } ?: savedAudit)?.let { it + "\n\n" } ?: "") + HealthReport.markdown(incidents, overall, Diagnostics.build, last, Diagnostics.exitCoverage(), Diagnostics.resources(app))
            else HealthReport.json(incidents, overall, Diagnostics.build, last)
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text), "مشاركة تقرير الصحة"))
    }

    AlertDialog(onDismissRequest = onClose, title = { Text("صحة إيجل") }, text = {
        LazyColumn(Modifier.heightIn(max = 460.dp)) {
            item {
                Text(HealthReport.label(overall), style = MaterialTheme.typography.titleSmall)
                Text("الإصدار: ${Diagnostics.build}", style = MaterialTheme.typography.bodySmall)
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                HealthReport.coverage(Diagnostics.exitCoverage()).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(Diagnostics.resources(app), style = MaterialTheme.typography.bodySmall)
                // Stacked, not in a Row: narrow screens hid the third button before.
                TextButton(enabled = !busy, onClick = { scope.launch { busy = true
                    withContext(Dispatchers.IO) { Diagnostics.check(app, daily = true) }; load(); busy = false } }) { Text("افحص الآن") }
                TextButton(enabled = !busy, onClick = { scope.launch {
                    busy = true
                    audit = null
                    try {
                        audit = withContext(Dispatchers.IO) { ComprehensiveAudit.run(app) }
                        load()
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { problem = "تعذّر إكمال الفحص الشامل أو حفظه." }
                    finally { busy = false }
                } }) { Text("الفحص الذاتي الشامل") }
                if (audit == null) Text(savedAudit ?: "لا يوجد تقرير شامل حديث لهذا الإصدار.", style = MaterialTheme.typography.bodySmall)
                audit?.let { report ->
                    Text(if (report.complete) "اكتملت الفحوص المسجلة" else "التغطية غير مكتملة — لا يمكن تأكيد سلامة التطبيق")
                    report.results.forEach { result ->
                        Text("${result.domain.name}: ${result.status.name} — ${result.detail}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                TextButton(onClick = { share(true) }) { Text("مشاركة التقرير (لـ ChatGPT / Claude / Codex)") }
                TextButton(onClick = { share(false) }) { Text("مشاركة بصيغة JSON") }
            }
            val open = openFirst(incidents)
            if (open.isEmpty()) item { Text("لا حوادث مفتوحة.") }
            items(open, key = { it.fingerprint }) { i ->
                Column(Modifier.padding(top = 10.dp)) {
                    Text("${i.severity} · ${i.title}", style = MaterialTheme.typography.titleSmall)
                    Text("${i.component} · ${i.status} · السبب: ${i.cause} · ${i.count}×", style = MaterialTheme.typography.bodySmall)
                    if (i.observed.isNotBlank()) Text(i.observed, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
}

/** Open incidents, most severe first, newest first within a severity (resolved ones are only counted in the report). */
internal fun openFirst(incidents: List<Incident>) = incidents.filter { it.open }
    .sortedWith(compareBy<Incident> { it.severity }.thenByDescending { it.lastSeen })
