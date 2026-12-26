package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.live.LiveEvidenceKind
import org.ecangi.agent.iaaa.live.LiveExecutionEvent
import org.ecangi.agent.iaaa.live.LivePhase
import org.ecangi.agent.iaaa.live.LiveReason
import org.ecangi.agent.iaaa.live.LiveTool

/** Visible proof, not generic tool success. A missing or mismatched write receipt never gets the success label. */
internal fun liveDisplayPhase(event: LiveExecutionEvent): LivePhase {
    if (event.phase != LivePhase.VERIFIED) return event.phase
    val evidence = event.evidence
    val supportedReceipt = when (event.tool) {
        LiveTool.SAVE_FILE ->
            evidence?.kind == LiveEvidenceKind.TEXT_READ_BACK && (evidence.bytes ?: 0) > 0
        LiveTool.CREATE_DOCUMENT, LiveTool.EDIT_DOCUMENT ->
            evidence != null && (evidence.bytes ?: 0) > 0 &&
                (evidence.kind == LiveEvidenceKind.TEXT_READ_BACK ||
                    (evidence.kind == LiveEvidenceKind.DOCUMENT_STRUCTURE && evidence.contentVerified))
        // Reads prove retrieval only; they do not prove complete coverage or correctness.
        LiveTool.MOVE_PHOTOS -> evidence?.kind == LiveEvidenceKind.PHOTO_DESTINATION &&
            (evidence.requestedItems ?: 0) > 0 && evidence.movedItems != null && evidence.alreadyInDestination != null &&
            evidence.movedItems >= 0 && evidence.alreadyInDestination >= 0 &&
            evidence.movedItems + evidence.alreadyInDestination == evidence.requestedItems
        LiveTool.READ_FILE, LiveTool.READ_DOCUMENT, LiveTool.READ_WEB_PAGE -> false
    }
    return if (supportedReceipt) LivePhase.VERIFIED else LivePhase.UNVERIFIED
}

/** Proof he can read; an unconfirmed one only for a document, whose file is there. */
private fun showsEvidence(event: LiveExecutionEvent, phase: LivePhase): Boolean = when (phase) {
    LivePhase.VERIFIED, LivePhase.OBSERVED -> true
    LivePhase.UNVERIFIED -> event.tool in setOf(LiveTool.CREATE_DOCUMENT, LiveTool.EDIT_DOCUMENT)
    else -> false
}

private fun LiveTool.title(): Int = when (this) {
    LiveTool.SAVE_FILE -> R.string.live_workspace_save
    LiveTool.EDIT_DOCUMENT -> R.string.live_workspace_edit
    LiveTool.CREATE_DOCUMENT -> R.string.live_workspace_create
    LiveTool.READ_FILE -> R.string.live_workspace_read
    LiveTool.READ_DOCUMENT -> R.string.live_workspace_document
    LiveTool.READ_WEB_PAGE -> R.string.live_workspace_web
    LiveTool.MOVE_PHOTOS -> R.string.live_workspace_photos_move
}

private fun LivePhase.label(): Int = when (this) {
    LivePhase.RUNNING -> R.string.live_workspace_working
    LivePhase.WAITING_APPROVAL -> R.string.live_workspace_approval
    LivePhase.BLOCKED -> R.string.live_workspace_blocked
    LivePhase.FAILED -> R.string.live_workspace_failed
    LivePhase.UNVERIFIED -> R.string.live_workspace_unverified
    LivePhase.OBSERVED -> R.string.live_workspace_observed
    LivePhase.VERIFIED -> R.string.live_workspace_verified
    LivePhase.CANCELLED -> R.string.live_workspace_cancelled
}

private fun LiveEvidenceKind.label(): Int = when (this) {
    LiveEvidenceKind.TEXT_READ_BACK -> R.string.live_workspace_text_readback
    LiveEvidenceKind.PDF_STRUCTURE -> R.string.live_workspace_pdf_structure
    LiveEvidenceKind.LOCAL_TEXT_READ -> R.string.live_workspace_local_read
    LiveEvidenceKind.DOCUMENT_STRUCTURE -> R.string.live_workspace_document_structure
    LiveEvidenceKind.DOCUMENT_EXTRACTED -> R.string.live_workspace_document_extracted
    LiveEvidenceKind.WEB_TEXT_RETRIEVED -> R.string.live_workspace_web_retrieved
    LiveEvidenceKind.WEB_PARTIAL -> R.string.live_workspace_web_partial
    LiveEvidenceKind.PHOTO_DESTINATION -> R.string.live_workspace_photo_destination
}

private fun LiveReason.label(): Int = when (this) {
    LiveReason.APPROVAL_REQUIRED -> R.string.live_workspace_reason_approval
    LiveReason.APPROVAL_PREVIEW_TOO_LARGE -> R.string.live_workspace_reason_preview_too_large
    LiveReason.APPROVAL_NOT_GRANTED -> R.string.live_workspace_reason_no_approval
    LiveReason.OUTSIDE_SCOPE -> R.string.live_workspace_reason_scope
    LiveReason.TOOL_UNAVAILABLE -> R.string.live_workspace_reason_unavailable
    LiveReason.INVALID_INPUT -> R.string.live_workspace_reason_invalid
    LiveReason.TOOL_ERROR -> R.string.live_workspace_reason_error
    LiveReason.RECEIPT_MISSING -> R.string.live_workspace_reason_receipt
    LiveReason.WEB_ACCESS_DENIED -> R.string.live_workspace_reason_web_denied
    LiveReason.WEB_TIMEOUT -> R.string.live_workspace_reason_web_timeout
    LiveReason.WEB_UNAVAILABLE -> R.string.live_workspace_reason_web_unavailable
    LiveReason.CANCELLED -> R.string.live_workspace_reason_cancelled
    LiveReason.OUTCOME_UNKNOWN -> R.string.live_workspace_reason_unknown
}

private val workSurface get() = EaglePalette.Panel
private val workOutline get() = EaglePalette.Outline
private val workTitle get() = EaglePalette.Ink
private val workDetails get() = EaglePalette.Subtle
private val workAction get() = EaglePalette.Cyan

private fun LivePhase.tint(): Color = when (this) {
    LivePhase.VERIFIED -> EaglePalette.Green
    LivePhase.FAILED, LivePhase.BLOCKED -> EaglePalette.Red
    LivePhase.WAITING_APPROVAL, LivePhase.UNVERIFIED -> EaglePalette.Amber
    else -> workAction
}

/**
 * Read-only projection of the current turn's in-memory tool receipts. It never dispatches work,
 * requests access, approves actions, generates progress, or treats a model response as proof.
 */
@Composable
internal fun LiveWorkspacePanel(
    events: List<LiveExecutionEvent>,
    modifier: Modifier = Modifier,
    approvalDialogOpen: Boolean = false
) {
    val latest = events.lastOrNull() ?: return
    val approvalPending = approvalDialogOpen || events.any { it.phase == LivePhase.WAITING_APPROVAL }
    // Closing/switching the turn or showing a real approval discards expanded state.
    var showDetails by remember(latest.turnId, approvalPending) { mutableStateOf(false) }
    // P6 (owner's phone test, build 770): the panel itself can be hidden until the next request; it comes back on its
    // own for a new turn or a pending approval, so nothing that needs him is ever hidden.
    var hidden by remember(latest.turnId, approvalPending) { mutableStateOf(false) }
    if (hidden && !approvalPending) return
    val phase = liveDisplayPhase(latest)
    val active = phase == LivePhase.RUNNING || approvalPending
    // Owner's choice (Dec 10 2026): one small live line while Eagle works; it fades away a few seconds after the step ends.
    androidx.compose.runtime.LaunchedEffect(latest.turnId, latest.callId, phase, showDetails) {
        if (!active && !showDetails) { kotlinx.coroutines.delay(LIVE_LINE_LINGER_MS); hidden = true }
    }
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("eagle-live-workspace"),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = workSurface, contentColor = workTitle),
        border = BorderStroke(1.dp, workOutline)
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                PulseDot(phase.tint(), pulsing = active)
                androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 8.dp))
                Row(Modifier.weight(1f), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    // An indexed extract is an observation, never a direct publisher response. Its source must
                    // be visible even with the compact receipt closed; the expanded log already shows it.
                    val indexed = latest.evidence?.takeIf { phase == LivePhase.OBSERVED && it.webViaIndex }
                    if (indexed != null && !showDetails) {
                        Text(stringResource(R.string.live_workspace_web_indexed),
                            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.labelLarge, color = phase.tint(), maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        indexed.webHost?.let { host ->
                            Text(host, Modifier.weight(1f).testTag("eagle-live-web-host"),
                                style = MaterialTheme.typography.labelSmall, color = workDetails,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        Text(stringResource(latest.tool.title()) + " · ", Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(phase.label()), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.labelLarge, color = phase.tint(), maxLines = 1)
                    }
                }
                TextButton(
                    onClick = { showDetails = !showDetails },
                    enabled = !approvalPending,
                    modifier = Modifier.testTag("eagle-live-workspace-details").why(WhyNot.approval(approvalPending))
                ) {
                    Text(stringResource(R.string.live_workspace_details), color = if (approvalPending) workDetails else workAction)
                }
                TextButton(
                    onClick = { hidden = true },
                    enabled = !approvalPending,
                    modifier = Modifier.testTag("eagle-live-workspace-hide").why(WhyNot.approval(approvalPending))
                ) {
                    Text(stringResource(R.string.live_workspace_hide), color = if (approvalPending) workDetails else workAction)
                }
            }
            // Read-only details are inline, so an approval never replaces a second Android dialog.
            if (showDetails && !approvalPending) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).testTag("eagle-live-workspace-log"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(events.asReversed(), key = { "${it.turnId}:${it.callId}" }) { event ->
                        WorkspaceEventRow(event, Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
                    }
                }
            }
        }
    }
}

internal const val LIVE_LINE_LINGER_MS = 4_000L

/** Moves while Eagle works. When he turned animations off on his phone, it stays full and still (ACC-09). */
@Composable
internal fun pulse(on: Boolean): Float = if (!on) 1f else
    androidx.compose.animation.core.rememberInfiniteTransition(label = "pulse").animateFloat(0.3f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(700),
            androidx.compose.animation.core.RepeatMode.Reverse), label = "alpha").value

/** A small dot that breathes while Eagle is working and stays still once the step is over. */
@Composable
private fun PulseDot(color: Color, pulsing: Boolean) {
    val alpha = pulse(pulsing)
    androidx.compose.foundation.layout.Box(Modifier.padding(4.dp).size(10.dp).alpha(alpha).clip(CircleShape).background(color))
}

@Composable
private fun WorkspaceEventRow(
    event: LiveExecutionEvent,
    modifier: Modifier = Modifier,
    announce: Boolean = false
) {
    val phase = liveDisplayPhase(event)
    Column(modifier.fillMaxWidth().padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            stringResource(event.tool.title()),
            style = MaterialTheme.typography.bodyMedium,
            color = workTitle
        )
        val phaseLabel = phase.label()
        Text(
            stringResource(phaseLabel),
            modifier = if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            style = MaterialTheme.typography.labelMedium,
            color = phase.tint()
        )
        if (showsEvidence(event, phase)) {
            event.evidence?.let { evidence ->
                evidence.displayName?.let { name ->
                    Text(name, style = MaterialTheme.typography.bodyMedium, color = workTitle,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(stringResource(if (evidence.webViaIndex) R.string.live_workspace_web_indexed
                    else evidence.kind.label()), style = MaterialTheme.typography.bodySmall, color = workDetails)
                evidence.webHost?.let { host ->
                    Text(host, style = MaterialTheme.typography.labelSmall, color = workDetails,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("eagle-live-web-host"))
                }
                if (evidence.kind in setOf(LiveEvidenceKind.PDF_STRUCTURE, LiveEvidenceKind.DOCUMENT_STRUCTURE) && !evidence.contentVerified) {
                    Text(stringResource(R.string.live_workspace_file_content_unchecked), style = MaterialTheme.typography.bodySmall, color = workDetails)
                }
                if (evidence.kind == LiveEvidenceKind.PHOTO_DESTINATION) {
                    val moved = evidence.movedItems ?: 0
                    val already = evidence.alreadyInDestination ?: 0
                    val requested = evidence.requestedItems ?: 0
                    Text(stringResource(R.string.live_workspace_photo_counts, moved, already, requested - moved - already),
                        style = MaterialTheme.typography.bodySmall, color = workDetails)
                }
                val metrics = listOfNotNull(
                    evidence.bytes?.takeIf { it >= 0 }?.let { stringResource(R.string.live_workspace_bytes, it) },
                    evidence.textCharacters?.takeIf { it >= 0 }?.let { stringResource(R.string.live_workspace_characters, it) },
                    evidence.httpStatus?.takeIf { it in 100..599 }?.let { stringResource(R.string.live_workspace_http, it) }
                )
                if (metrics.isNotEmpty()) {
                    Text(metrics.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = workDetails)
                }
            }
        }
        event.reason?.let { reason ->
            Text(
                stringResource(reason.label()),
                style = MaterialTheme.typography.bodySmall,
                color = workDetails,
                maxLines = if (announce) 2 else 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
