package org.ecangi.agent.cleanv2.components

import android.content.Intent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.diag.Diagnostics
import org.ecangi.agent.iaaa.diag.HealthReport
import org.ecangi.agent.iaaa.diag.HealthDetails
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.selfcheck.AuditReport
import org.ecangi.agent.iaaa.selfcheck.AuditDecision
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioReport
import org.ecangi.agent.iaaa.selfcheck.AuditSpendLedger
import org.ecangi.agent.iaaa.selfcheck.AuditSuiteRunner
import java.io.File
import org.ecangi.agent.iaaa.diag.Incident
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope

/** Phase 5A: Eagle's own health — what it found, the evidence, what it cannot see; shared only when he taps it. */
@Composable
fun HealthDialog(onClose: () -> Unit) = HealthDialog(onSuiteStarted = { _, _ -> }, onClose = onClose)

@Composable
internal fun HealthDialog(onSuiteStarted: (Job, java.util.UUID) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    // As in learningScreen: what is shown changes on the main thread only.
    val scope = rememberMainScope()
    var incidents by remember { mutableStateOf(emptyList<Incident>()) }
    var incidentsLoaded by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<HealthDetails?>(null) }
    var copied by remember { mutableStateOf(false) }
    var audit by remember { mutableStateOf<AuditReport.Export?>(null) }
    var currentCheck by remember { mutableStateOf<AuditReport.Export?>(null) }
    val exportable = currentCheck ?: audit
    var auditCopied by remember { mutableStateOf(false) }
    var pendingAuditExport by remember { mutableStateOf<String?>(null) }
    val auditExportError = stringResource(R.string.health_audit_save_error)
    val saveAudit = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val evidence = pendingAuditExport
        pendingAuditExport = null
        if (uri != null && evidence != null) scope.launch {
            try {
                offMain {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw java.io.IOException("Report destination unavailable")
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(evidence) }
                }
            } catch (_: java.io.IOException) { problem = auditExportError }
              catch (_: SecurityException) { problem = auditExportError }
        }
    }
    suspend fun load() {
        details = offMain { HealthDetails.read(app) }
        val loaded = offMain { runCatching { Diagnostics.store(app).all() } }
        incidentsLoaded = loaded.isSuccess
        incidents = loaded.onFailure { problem = tr("تعذّر فتح سجل الصحة الآن (لم يتغيّر شيء).") }.getOrDefault(incidents)
        audit = offMain {
            try { AuditReport.read(app.noBackupFilesDir,
                java.time.Instant.now(), java.time.ZoneId.systemDefault()) }
            catch (_: java.io.IOException) { null }
            catch (_: SecurityException) { null }
        }
    }
    LaunchedEffect(Unit) { withContext(Dispatchers.Main.immediate) { load() } }
    val last = Diagnostics.lastCheck(app)
    val overall = if (!incidentsLoaded) HealthReport.Overall.UNKNOWN else
        HealthReport.overall(incidents, last, System.currentTimeMillis(), Diagnostics.exitCoverage(), Diagnostics.build)

    fun share(markdown: Boolean) {
        val sections = details ?: return
        val text = if (markdown) HealthReport.markdown(incidents, overall, Diagnostics.build, last, Diagnostics.exitCoverage(), Diagnostics.resources(app)) +
            "\n\n" + sections.markdown()
        else org.json.JSONObject(HealthReport.json(incidents, overall, Diagnostics.build, last))
            .put("activity", sections.json()).toString(2)
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text), tr("مشاركة تقرير الصحة")))
    }

    AlertDialog(onDismissRequest = onClose, title = { Text(tr("صحة إيجل")) }, text = {
        LazyColumn(Modifier.heightIn(max = 460.dp)) {
            item {
                Text(tr("الحالة الإجمالية للسجل: ") + tr(HealthReport.label(overall)), style = MaterialTheme.typography.titleSmall)
                Text(tr("الإصدار: %s", Diagnostics.build), style = MaterialTheme.typography.bodySmall)
                Text("Base: " + org.ecangi.agent.BuildConfig.EAGLE_BASE, style = MaterialTheme.typography.bodySmall)
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) }
                HealthReport.coverage(Diagnostics.exitCoverage()).forEach { Text(ReportWords.of(it), style = MaterialTheme.typography.bodySmall) }
                Text(Diagnostics.resources(app).lines().joinToString("\n", transform = ReportWords::of), style = MaterialTheme.typography.bodySmall)
                // Stacked, not in a Row: narrow screens hid the third button before.
                TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { scope.launch { busy = true
                    offMain { Diagnostics.check(app, daily = true) }; load(); busy = false } }) { Text(tr("افحص الآن")) }
                TextButton(enabled = details != null, modifier = Modifier.why(WhyNot.first((details == null) to WhyNot.LOADING)), onClick = {
                    val clip = ClipData.newPlainText("Eagle health summary", details?.clipboard(overall, Diagnostics.build, last,
                        incidents.count { it.open }, incidents.takeIf { incidentsLoaded }).orEmpty())
                    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    if (clipboard != null) { clipboard.setPrimaryClip(clip); copied = true }
                }) { Text(stringResource(if (copied) R.string.health_copy_done else R.string.health_copy_safe)) }
                TextButton(enabled = details != null, modifier = Modifier.why(WhyNot.first((details == null) to WhyNot.LOADING)), onClick = { share(true) }) { Text(tr("مشاركة التقرير (لـ ChatGPT / Claude / Codex)")) }
                TextButton(enabled = details != null, modifier = Modifier.why(WhyNot.first((details == null) to WhyNot.LOADING)), onClick = { share(false) }) { Text(tr("مشاركة بصيغة JSON")) }
                UpdateCheckRow()
                Text(stringResource(R.string.health_audit_heading), style = MaterialTheme.typography.titleSmall)
                SelfCheckControls(app.noBackupFilesDir, onSuiteStarted) { result -> currentCheck = result; auditCopied = false }
                if (exportable == null) Text(stringResource(R.string.health_audit_unavailable), style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = exportable != null, modifier = Modifier.why(WhyNot.first((exportable == null) to tr("شغّل الفحص الذاتي أولاً."))), onClick = {
                    val summary = exportable?.executive ?: return@TextButton
                    val clip = ClipData.newPlainText("Eagle Self-Audit", summary)
                    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                    context.getSystemService(ClipboardManager::class.java)?.let { it.setPrimaryClip(clip); auditCopied = true }
                }) { Text(stringResource(if (auditCopied) R.string.health_audit_copied else R.string.health_audit_copy)) }
                TextButton(enabled = exportable != null && pendingAuditExport == null, modifier = Modifier.why(WhyNot.first((exportable == null) to tr("شغّل الفحص الذاتي أولاً."), (pendingAuditExport != null) to WhyNot.WORKING)), onClick = {
                    pendingAuditExport = exportable?.technical ?: return@TextButton
                    saveAudit.launch("Eagle-Self-Audit.txt")
                }) { Text(stringResource(R.string.health_audit_share)) }
            }
            details?.let { visible ->
                item { healthServices(visible.services) }
                item {
                    Text(stringResource(R.string.health_local_spend), style = MaterialTheme.typography.titleSmall)
                    if (visible.spend == null) Text(stringResource(R.string.health_spend_unavailable))
                    else visible.spend.forEach { (provider, status) -> Text(ReportWords.of(visible.spendLine(provider, status)), style = MaterialTheme.typography.bodySmall) }
                    Text(stringResource(R.string.health_tool_failures), modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.health_failure_coverage), style = MaterialTheme.typography.bodySmall)
                    when {
                        visible.failures == null -> Text(stringResource(R.string.health_failure_unavailable))
                        visible.failures.isEmpty() -> Text(stringResource(R.string.health_failure_empty))
                    }
                }
                items(visible.failures.orEmpty()) { group -> Text(HealthWords.failure(group, stringResource(R.string.health_blocked_by_eagle)), modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall) }
            }
            val groups = HealthReport.openGroups(incidents, Diagnostics.build)
            if (groups.values.all { it.isEmpty() }) item { Text(tr("لا حوادث مفتوحة.")) }
            item {
                Text(tr("التقسيم بحسب الإصدار الذي سُجلت فيه الحادثة، لا إثباتاً لإصدار حدوثها. الحوادث السابقة لا تُعدّ محلولة تلقائياً."),
                    style = MaterialTheme.typography.bodySmall)
            }
            groups.forEach { (scope, rows) ->
                item(key = "build-scope-${scope.key}") {
                    Text("${tr(scope.arabic)} (${rows.size})", modifier = Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.titleSmall)
                }
                items(rows, key = { it.fingerprint }) { i ->
                    Column(Modifier.padding(top = 10.dp)) {
                        Text(HealthWords.title(i), style = MaterialTheme.typography.titleSmall)
                        Text(HealthWords.state(i), style = MaterialTheme.typography.bodySmall)
                        if (i.observed.isNotBlank()) Text(HealthWords.technical(i), style = MaterialTheme.typography.bodySmall)
                        incidentNotes(i)
                    }
                }
            }
            item { solvedIncidents(incidents) }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
}

/** Open incidents, most severe first, newest first within a severity (resolved ones are only counted in the report). */
internal fun openFirst(incidents: List<Incident>) = HealthReport.sortedOpen(incidents)

@Composable
private fun SelfCheckControls(
    directory: File, onSuiteStarted: (Job, java.util.UUID) -> Unit, onReport: (AuditReport.Export?) -> Unit
) {
    val scope = rememberMainScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var mode by remember { mutableStateOf(AuditRunPolicy.Mode.FIXTURE) }
    var result by remember { mutableStateOf<AuditSuiteRunner.Result?>(null) }
    var progress by remember { mutableStateOf<AuditSuiteRunner.Progress?>(null) }
    var ended by remember { mutableStateOf<AuditSuiteRunner.End?>(null) }
    var modeMenu by remember { mutableStateOf(false) }
    fun modeName(choice: AuditRunPolicy.Mode) = when (choice) {
        AuditRunPolicy.Mode.LOCAL -> R.string.health_suite_local
        AuditRunPolicy.Mode.FIXTURE -> R.string.health_suite_fixture
        AuditRunPolicy.Mode.LIVE -> R.string.health_suite_live
    }
    Box {
        TextButton(enabled = job == null, modifier = Modifier.why(WhyNot.working(job != null)), onClick = { modeMenu = true }) {
            Text(stringResource(R.string.health_suite_mode, stringResource(modeName(mode))))
        }
        DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
            for (choice in AuditRunPolicy.Mode.entries) {
                DropdownMenuItem(text = { Text(stringResource(modeName(choice))) }, onClick = {
                    mode = choice
                    modeMenu = false
                    ended = null
                })
            }
        }
    }
    Text(stringResource(when (mode) {
        AuditRunPolicy.Mode.LOCAL -> R.string.health_suite_local_ready
        AuditRunPolicy.Mode.FIXTURE -> R.string.health_suite_ready
        AuditRunPolicy.Mode.LIVE -> R.string.health_suite_unavailable
    }),
        style = MaterialTheme.typography.bodySmall)
    TextButton(enabled = job != null || mode != AuditRunPolicy.Mode.LIVE, modifier = Modifier.why(WhyNot.first((job == null && mode == AuditRunPolicy.Mode.LIVE) to stringResource(R.string.health_suite_unavailable))), onClick = {
        val active = job
        if (active != null) {
            ended = AuditSuiteRunner.End.STOPPED
            active.cancel()
        } else {
            val selected = mode
            onReport(null)
            ended = null
            result = null
            progress = null
            val suiteId = java.util.UUID.randomUUID()
            val startedAt = SystemClock.elapsedRealtime()
            val count = java.util.concurrent.atomic.AtomicInteger()
            val activeRun = scope.launch(start = CoroutineStart.LAZY) {
                var receiptEnd = AuditSuiteRunner.End.INCOMPLETE
                try {
                    val pair = offMain(Dispatchers.Default) {
                        val run = AuditSuiteRunner.run(selected, onTrialCompleted = count::set) { step ->
                            withContext(Dispatchers.Main) { progress = step }
                        }
                        count.set(run.trials.size)
                        val spend = try { AuditSpendLedger(File(directory, "self-audit/spend.json")).snapshot() }
                            catch (_: java.io.IOException) { null }
                            catch (_: SecurityException) { null }
                        val report = AuditScenarioReport.render(run.trials, spend, java.time.Instant.now(), java.time.ZoneId.systemDefault(), run.end, run.meta, run.mode)
                        run to report
                    }
                    result = pair.first
                    ended = pair.first.end
                    onReport(pair.second)
                    receiptEnd = pair.first.end
                } catch (cancelled: CancellationException) {
                    receiptEnd = AuditSuiteRunner.End.STOPPED
                    ended = receiptEnd
                    throw cancelled
                } catch (_: Exception) {
                    ended = AuditSuiteRunner.End.INCOMPLETE
                } finally {
                    val receipt = AuditSuiteRunner.DurationReceipt(suiteId, android.os.Build.VERSION.SDK_INT,
                        selected, startedAt, SystemClock.elapsedRealtime(), count.get(), receiptEnd)
                    Log.i("EagleSelfCheck", receipt.line())
                    job = null
                }
            }
            job = activeRun
            onSuiteStarted(activeRun, suiteId)
            activeRun.start()
        }
    }) { Text(stringResource(if (job == null) R.string.health_suite_start else R.string.health_suite_stop)) }
    if (job != null) progress?.let { step ->
        Text(stringResource(R.string.health_suite_current, step.scenario, step.attempt, step.maximumPerVariant, step.executed))
    }
    val outcome = ended
    if (outcome == AuditSuiteRunner.End.COMPLETED) result?.let { run ->
        val title = if (run.mode == AuditRunPolicy.Mode.LOCAL) R.string.health_suite_local_finished else R.string.health_suite_finished
        Text(stringResource(title, run.trials.count { it.verdict == AuditDecision.Verdict.PASS },
            run.trials.size, run.missing.size), modifier = Modifier.testTag("health-selfcheck-finished"))
    } else if (outcome != null) Text(stringResource(when (outcome) {
        AuditSuiteRunner.End.STOPPED -> R.string.health_suite_stopped
        AuditSuiteRunner.End.CRITICAL_FAIL -> R.string.health_suite_critical
        AuditSuiteRunner.End.UNSUPPORTED_MODE -> R.string.health_suite_unavailable
        else -> R.string.health_suite_incomplete
    }))
}
