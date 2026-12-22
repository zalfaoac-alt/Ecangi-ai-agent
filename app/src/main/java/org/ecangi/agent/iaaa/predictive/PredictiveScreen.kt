package org.ecangi.agent.iaaa.predictive

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.rememberServiceStopped
import org.ecangi.agent.iaaa.modules.ModuleRegistry

internal fun predictionLabel(kind: PredictionKind): Int = when (kind) {
    PredictionKind.OVERDUE_REVIEW -> R.string.predictive_overdue
    PredictionKind.UPCOMING_REVIEW -> R.string.predictive_due
    PredictionKind.FOLLOW_UP -> R.string.predictive_follow
    PredictionKind.OPPORTUNITY_REVIEW -> R.string.predictive_opportunity
    PredictionKind.DEADLINE_OVERLAP -> R.string.predictive_overlap
}

internal fun confidenceLabel(confidence: Confidence): Int = when (confidence) {
    Confidence.HYPOTHESIS -> R.string.predictive_hypothesis
    Confidence.RECORDED_ONLY -> R.string.predictive_recorded
    Confidence.SOURCE_BACKED -> R.string.predictive_source_backed
}

internal fun evidenceLabel(kind: EvidenceKind): Int = when (kind) {
    EvidenceKind.RECORDED -> R.string.predictive_recorded_evidence
    EvidenceKind.VERIFIED_SOURCE -> R.string.predictive_verified_evidence
    EvidenceKind.CONFIRMED_CONTEXT -> R.string.predictive_memory_evidence
}

private fun limitLabel(limit: PredictiveLimit): Int = when (limit) {
    PredictiveLimit.PROMISES_UNAVAILABLE -> R.string.predictive_promises_unavailable
    PredictiveLimit.RADAR_UNAVAILABLE -> R.string.predictive_radar_unavailable
    PredictiveLimit.INSIGHT_UNAVAILABLE -> R.string.predictive_insight_unavailable
    PredictiveLimit.MEMORY_UNAVAILABLE -> R.string.predictive_memory_unavailable
}

/** A notification opens only a review already permitted by the active module and Stop state. */
@Composable
internal fun predictiveNotificationDestination(onClose: () -> Unit) {
    val stopped = rememberServiceStopped()
    if (stopped) { LaunchedEffect(Unit) { onClose() }; return }
    val context = LocalContext.current.applicationContext
    val registry = remember(context) { ModuleRegistry.forApp(context) }
    val rows by registry.rows.collectAsState()
    if (rows.any { it.id == PredictiveModule.ID && it.enabled }) predictiveScreen(registry, onClose)
    else LaunchedEffect(Unit) { onClose() }
}

@Composable
internal fun predictiveScreen(registry: ModuleRegistry, onClose: () -> Unit) {
    val localized = LocalContext.current
    val configuration = LocalConfiguration.current
    // Resolve the selected UI locale before crossing into the platform Dialog's window.
    val resources = remember(localized, configuration) { localized.resources }
    val context = localized.applicationContext
    val runtime = remember(context) { PredictiveRuntime.get(context) }
    val consent by runtime.consent.collectAsState()
    val rows by registry.rows.collectAsState()
    val scope = rememberCoroutineScope()
    var promises by remember(consent) { mutableStateOf(consent.promises) }
    var radar by remember(consent) { mutableStateOf(consent.radar) }
    var daily by remember(consent) { mutableStateOf(consent.daily) }
    var result by remember { mutableStateOf<PredictiveResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var evidenceChanged by remember { mutableStateOf(false) }
    val visible = result?.takeIf { runtime.current(registry, it.lease) }
    // rows is intentionally a refresh key: disabling/re-enabling any selected source invalidates the previous projection.
    LaunchedEffect(consent, rows) {
        result = null
        error = false
        evidenceChanged = false
        if (consent.token.isNotBlank() && (consent.promises || consent.radar)) {
            busy = true
            try { result = runtime.scan(registry, consent.token, false); error = result == null }
            catch (cancel: CancellationException) { result = null; throw cancel }
            catch (_: PredictiveEvidenceChanged) { result = null; evidenceChanged = true }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = false
        evidenceChanged = false
        scope.launch {
            try { action() }
            catch (cancel: CancellationException) { result = null; throw cancel }
            catch (_: PredictiveEvidenceChanged) { result = null; evidenceChanged = true }
            catch (_: Exception) { error = true; result = null }
            finally { busy = false }
        }
    }
    val dirty = promises != consent.promises || radar != consent.radar || daily != consent.daily
    AlertDialog(onDismissRequest = onClose, title = { Text(resources.getString(R.string.predictive_title)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                .testTag("predictive-screen")) {
                Text(resources.getString(R.string.predictive_privacy))
                sourceSwitch(resources.getString(R.string.predictive_promises), promises, !busy, "predictive-promises") { promises = it }
                sourceSwitch(resources.getString(R.string.predictive_radar), radar, !busy, "predictive-radar") { radar = it }
                sourceSwitch(resources.getString(R.string.predictive_daily), daily, !busy && (promises || radar), "predictive-daily") { daily = it }
                TextButton(enabled = !busy && dirty, modifier = Modifier.testTag("predictive-save"), onClick = {
                    result = null
                    run {
                        error = !withContext(Dispatchers.IO) { runtime.configure(registry, promises, radar, daily) }
                    }
                }) { Text(resources.getString(R.string.predictive_save)) }
                TextButton(enabled = !busy && !dirty && consent.token.isNotBlank() &&
                    (consent.promises || consent.radar), modifier = Modifier.testTag("predictive-refresh"), onClick = {
                    run {
                        result = null
                        result = runtime.scan(registry, consent.token, false)
                        error = result == null
                    }
                }) { Text(resources.getString(R.string.predictive_refresh)) }
                if (busy) Text(resources.getString(R.string.predictive_busy))
                if (error) Text(resources.getString(R.string.predictive_failed), color = MaterialTheme.colorScheme.error)
                if (evidenceChanged) Text(resources.getString(R.string.predictive_evidence_changed),
                    color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("predictive-evidence-changed"))
                if (!dirty && visible != null) {
                    Text(resources.getString(R.string.predictive_as_of, PredictiveScanPolicy.displayedTime(visible.asOf)))
                    visible.limits.forEach { Text(resources.getString(limitLabel(it)), color = MaterialTheme.colorScheme.error) }
                    if (visible.batch.hiddenOverdue > 0) Text(resources.getString(R.string.predictive_more_overdue, visible.batch.hiddenOverdue),
                        modifier = Modifier.testTag("predictive-hidden-overdue"))
                    if (visible.batch.hiddenUpcoming > 0) Text(resources.getString(R.string.predictive_more_upcoming, visible.batch.hiddenUpcoming),
                        modifier = Modifier.testTag("predictive-hidden-upcoming"))
                    if (visible.cards.isEmpty() && visible.limits.isEmpty()) Text(resources.getString(R.string.predictive_empty))
                    visible.cards.forEach { item ->
                        HorizontalDivider()
                        predictiveCard(resources, item, !busy) { response ->
                            run {
                                val saved = runtime.feedback(registry, visible, item.id, response)
                                if (!saved) { error = true; result = null }
                                else result = runtime.scan(registry, consent.token, false)
                            }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text(resources.getString(R.string.predictive_close)) } })
}

@Composable
private fun sourceSwitch(label: String, checked: Boolean, enabled: Boolean, tag: String, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Checkbox(checked = checked, onCheckedChange = change, enabled = enabled, modifier = Modifier.testTag(tag))
        Text(label)
    }
}

@Composable
private fun predictiveCard(resources: android.content.res.Resources, item: Prediction, enabled: Boolean, response: (Feedback) -> Unit) {
    Column(Modifier.testTag("predictive-card-${item.id}")) {
        Text(resources.getString(predictionLabel(item.kind)), style = MaterialTheme.typography.titleMedium)
        Text(resources.getString(confidenceLabel(item.confidence)))
        item.titles.forEach { Text(it) }
        Text(resources.getString(R.string.predictive_date, item.due.toString()))
        Text(resources.getString(R.string.predictive_rank, item.relevance))
        SelectionContainer {
            Column {
                item.evidence.forEach { evidence ->
                    Text(resources.getString(evidenceLabel(evidence.kind)), style = MaterialTheme.typography.labelMedium)
                    Text(evidence.quote)
                    Text(evidence.ref, style = MaterialTheme.typography.bodySmall)
                    Text(PredictiveScanPolicy.displayedTime(evidence.observedAt), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Row {
            TextButton(enabled = enabled, onClick = { response(Feedback.USEFUL) },
                modifier = Modifier.testTag("predictive-useful-${item.id}")) { Text(resources.getString(R.string.predictive_useful)) }
            TextButton(enabled = enabled, onClick = { response(Feedback.DISMISS) },
                modifier = Modifier.testTag("predictive-dismiss-${item.id}")) { Text(resources.getString(R.string.predictive_dismiss)) }
        }
    }
}
