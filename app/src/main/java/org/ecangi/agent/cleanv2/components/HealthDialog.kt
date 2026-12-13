package org.ecangi.agent.cleanv2.components

import android.content.Intent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.diag.Diagnostics
import org.ecangi.agent.iaaa.diag.HealthReport
import org.ecangi.agent.iaaa.diag.HealthDetails
import org.ecangi.agent.R
import org.ecangi.agent.BuildConfig
import org.ecangi.agent.iaaa.selfcheck.AuditReport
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
    var details by remember { mutableStateOf<HealthDetails?>(null) }
    var copied by remember { mutableStateOf(false) }
    var audit by remember { mutableStateOf<AuditReport.Export?>(null) }
    var auditCopied by remember { mutableStateOf(false) }
    var pendingAuditExport by remember { mutableStateOf<String?>(null) }
    val auditExportError = stringResource(R.string.health_audit_save_error)
    val saveAudit = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val evidence = pendingAuditExport
        pendingAuditExport = null
        if (uri != null && evidence != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw java.io.IOException("Report destination unavailable")
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(evidence) }
                }
            } catch (_: java.io.IOException) { problem = auditExportError }
              catch (_: SecurityException) { problem = auditExportError }
        }
    }
    suspend fun load() {
        details = withContext(Dispatchers.IO) { HealthDetails.read(app) }
        incidents = withContext(Dispatchers.IO) { runCatching { Diagnostics.store(app).all() } }
            .onFailure { problem = "تعذّر فتح سجل الصحة الآن (لم يتغيّر شيء)." }.getOrDefault(incidents)
        audit = withContext(Dispatchers.IO) {
            try { AuditReport.read(app.noBackupFilesDir, BuildConfig.VERSION_NAME, BuildConfig.AUDIT_COMMIT,
                java.time.Instant.now(), java.time.ZoneId.systemDefault()) }
            catch (_: java.io.IOException) { null }
            catch (_: SecurityException) { null }
        }
    }
    LaunchedEffect(Unit) { load() }
    val last = Diagnostics.lastCheck(app)
    val overall = HealthReport.overall(incidents, last, System.currentTimeMillis(), Diagnostics.exitCoverage(), Diagnostics.build)

    fun share(markdown: Boolean) {
        val sections = details ?: return
        val text = if (markdown) HealthReport.markdown(incidents, overall, Diagnostics.build, last, Diagnostics.exitCoverage(), Diagnostics.resources(app)) +
            "\n\n" + sections.markdown()
        else org.json.JSONObject(HealthReport.json(incidents, overall, Diagnostics.build, last))
            .put("activity", sections.json()).toString(2)
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text), "مشاركة تقرير الصحة"))
    }

    AlertDialog(onDismissRequest = onClose, title = { Text("صحة إيجل") }, text = {
        LazyColumn(Modifier.heightIn(max = 460.dp)) {
            item {
                Text("الحالة الإجمالية للسجل: " + HealthReport.label(overall), style = MaterialTheme.typography.titleSmall)
                Text("الإصدار: ${Diagnostics.build}", style = MaterialTheme.typography.bodySmall)
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                HealthReport.coverage(Diagnostics.exitCoverage()).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(Diagnostics.resources(app), style = MaterialTheme.typography.bodySmall)
                // Stacked, not in a Row: narrow screens hid the third button before.
                TextButton(enabled = !busy, onClick = { scope.launch { busy = true
                    withContext(Dispatchers.IO) { Diagnostics.check(app, daily = true) }; load(); busy = false } }) { Text("افحص الآن") }
                TextButton(enabled = details != null, onClick = {
                    val clip = ClipData.newPlainText("Eagle health summary", details?.clipboard(overall, Diagnostics.build, last,
                        incidents.count { it.open }).orEmpty())
                    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    if (clipboard != null) { clipboard.setPrimaryClip(clip); copied = true }
                }) { Text(stringResource(if (copied) R.string.health_copy_done else R.string.health_copy_safe)) }
                TextButton(enabled = details != null, onClick = { share(true) }) { Text("مشاركة التقرير (لـ ChatGPT / Claude / Codex)") }
                TextButton(enabled = details != null, onClick = { share(false) }) { Text("مشاركة بصيغة JSON") }
                Text(stringResource(R.string.health_audit_heading), style = MaterialTheme.typography.titleSmall)
                if (audit == null) Text(stringResource(R.string.health_audit_unavailable), style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = audit != null, onClick = {
                    val summary = audit?.executive ?: return@TextButton
                    val clip = ClipData.newPlainText("Eagle Self-Audit", summary)
                    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                    context.getSystemService(ClipboardManager::class.java)?.let { it.setPrimaryClip(clip); auditCopied = true }
                }) { Text(stringResource(if (auditCopied) R.string.health_audit_copied else R.string.health_audit_copy)) }
                TextButton(enabled = audit != null && pendingAuditExport == null, onClick = {
                    pendingAuditExport = audit?.technical ?: return@TextButton
                    saveAudit.launch("Eagle-Self-Audit.txt")
                }) { Text(stringResource(R.string.health_audit_share)) }
            }
            details?.let { visible ->
                item {
                    Text(stringResource(R.string.health_local_spend), style = MaterialTheme.typography.titleSmall)
                    if (visible.spend == null) Text(stringResource(R.string.health_spend_unavailable))
                    else visible.spend.forEach { (provider, status) -> Text(visible.spendLine(provider, status), style = MaterialTheme.typography.bodySmall) }
                    Text(stringResource(R.string.health_tool_failures), modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.health_failure_coverage), style = MaterialTheme.typography.bodySmall)
                    when {
                        visible.failures == null -> Text(stringResource(R.string.health_failure_unavailable))
                        visible.failures.isEmpty() -> Text(stringResource(R.string.health_failure_empty))
                    }
                }
                items(visible.failures.orEmpty()) { group -> Text(visible.line(group, stringResource(R.string.health_blocked_by_eagle)), modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall) }
            }
            val groups = HealthReport.openGroups(incidents, Diagnostics.build)
            if (groups.values.all { it.isEmpty() }) item { Text("لا حوادث مفتوحة.") }
            item {
                Text("التقسيم بحسب الإصدار الذي سُجلت فيه الحادثة، لا إثباتاً لإصدار حدوثها. الحوادث السابقة لا تُعدّ محلولة تلقائياً.",
                    style = MaterialTheme.typography.bodySmall)
            }
            groups.forEach { (scope, rows) ->
                item(key = "build-scope-${scope.key}") {
                    Text("${scope.arabic} (${rows.size})", modifier = Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.titleSmall)
                }
                items(rows, key = { it.fingerprint }) { i ->
                    Column(Modifier.padding(top = 10.dp)) {
                        Text("${i.severity} · ${i.title}", style = MaterialTheme.typography.titleSmall)
                        Text("${i.component} · ${i.status} · السبب: ${i.cause} · ${i.count}×", style = MaterialTheme.typography.bodySmall)
                        if (i.observed.isNotBlank()) Text(i.observed, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
}

/** Open incidents, most severe first, newest first within a severity (resolved ones are only counted in the report). */
internal fun openFirst(incidents: List<Incident>) = HealthReport.sortedOpen(incidents)
