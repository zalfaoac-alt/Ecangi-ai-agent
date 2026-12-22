package org.ecangi.agent.iaaa.predictive

import android.content.res.Resources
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
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.rememberServiceStopped
import org.ecangi.agent.iaaa.modules.ModuleRegistry

private typealias ReviewAction = suspend PredictiveReviewState.() -> Unit

/** A notification opens only a review already permitted by the active module and Stop state. */
@Composable
internal fun predictiveNotificationDestination(onClose: () -> Unit) {
    val stopped = rememberServiceStopped()
    val context = LocalContext.current.applicationContext
    val registry = remember(context) { ModuleRegistry.forApp(context) }
    val rows by registry.rows.collectAsState()
    if (!stopped && rows.any { it.id == PredictiveModule.ID && it.enabled }) predictiveScreen(registry, onClose)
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
    val state = remember(runtime, registry) { PredictiveReviewState(runtime, registry) }
    val consent by runtime.consent.collectAsState()
    val rows by registry.rows.collectAsState()
    val scope = rememberCoroutineScope()
    // rows is intentionally a refresh key: disabling/re-enabling any selected source invalidates the previous result.
    LaunchedEffect(consent, rows) { state.reload(consent) }
    val shown = state.visible()
    AlertDialog(onDismissRequest = onClose, title = { Text(resources.getString(R.string.predictive_title)) },
        text = { review(resources, state, consent, shown) { action -> state.launch(scope, action) } },
        confirmButton = { TextButton(onClick = onClose) { Text(resources.getString(R.string.predictive_close)) } })
}

@Composable
private fun review(resources: Resources, state: PredictiveReviewState, consent: PredictiveConsent,
                   shown: PredictiveResult?, perform: (ReviewAction) -> Unit) {
    var selection by remember(consent) { mutableStateOf(PredictiveSelection(consent)) }
    val idle = !state.busy
    Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())
        .testTag("predictive-screen")) {
        Text(resources.getString(R.string.predictive_privacy))
        sources(resources, selection, idle) { selection = it }
        action(resources.getString(R.string.predictive_save), idle && selection.changed(consent), "predictive-save") {
            perform { save(selection) }
        }
        action(resources.getString(R.string.predictive_refresh), idle && selection.reviewable(consent),
            "predictive-refresh") { perform { read(consent.token) } }
        lines(resources, PredictiveContent.status(state))
        if (shown != null && !selection.changed(consent)) {
            lines(resources, PredictiveContent.summary(shown))
            shown.cards.forEach { item ->
                HorizontalDivider()
                predictiveCard(resources, item, idle) { response ->
                    perform { respond(shown, item.id, response) }
                }
            }
        }
    }
}

@Composable
private fun sources(resources: Resources, chosen: PredictiveSelection, idle: Boolean,
                    change: (PredictiveSelection) -> Unit) {
    sourceSwitch(resources.getString(R.string.predictive_promises), chosen.promises, idle, "predictive-promises") {
        change(chosen.copy(promises = it))
    }
    sourceSwitch(resources.getString(R.string.predictive_radar), chosen.radar, idle, "predictive-radar") {
        change(chosen.copy(radar = it))
    }
    sourceSwitch(resources.getString(R.string.predictive_daily), chosen.daily, idle && chosen.anySource,
        "predictive-daily") { change(chosen.copy(daily = it)) }
}

@Composable
private fun sourceSwitch(label: String, checked: Boolean, enabled: Boolean, tag: String, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Checkbox(checked = checked, onCheckedChange = change, enabled = enabled, modifier = Modifier.testTag(tag))
        Text(label)
    }
}

@Composable
private fun action(label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    TextButton(enabled = enabled, onClick = onClick, modifier = Modifier.testTag(tag)) { Text(label) }
}

@Composable
private fun lines(resources: Resources, items: List<PredictiveLine>) = items.forEach { line ->
    val text = when {
        line.text == null -> line.saved
        line.arg == null -> resources.getString(line.text)
        else -> resources.getString(line.text, line.arg)
    }
    val color = if (line.look == PredictiveLook.ERROR) MaterialTheme.colorScheme.error else Color.Unspecified
    val style = when (line.look) {
        PredictiveLook.TITLE -> MaterialTheme.typography.titleMedium
        PredictiveLook.LABEL -> MaterialTheme.typography.labelMedium
        PredictiveLook.SMALL -> MaterialTheme.typography.bodySmall
        else -> LocalTextStyle.current
    }
    Text(text, color = color, style = style, modifier = line.tag?.let { Modifier.testTag(it) } ?: Modifier)
}

@Composable
private fun predictiveCard(resources: Resources, item: Prediction, enabled: Boolean, response: (Feedback) -> Unit) {
    Column(Modifier.testTag("predictive-card-${item.id}")) {
        lines(resources, PredictiveContent.card(item))
        SelectionContainer { Column { lines(resources, PredictiveContent.evidence(item)) } }
        Row {
            action(resources.getString(R.string.predictive_useful), enabled, "predictive-useful-${item.id}") {
                response(Feedback.USEFUL)
            }
            action(resources.getString(R.string.predictive_dismiss), enabled, "predictive-dismiss-${item.id}") {
                response(Feedback.DISMISS)
            }
        }
    }
}
