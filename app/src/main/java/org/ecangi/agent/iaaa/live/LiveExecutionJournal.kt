package org.ecangi.agent.iaaa.live

import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

enum class LiveTool(val key: String, internal val writes: Boolean = false) {
    SAVE_FILE("save_to_file", true),
    READ_FILE("read_saved_file"),
    CREATE_DOCUMENT("create_document", true),
    EDIT_DOCUMENT("edit_document", true),
    READ_DOCUMENT("read_document"),
    READ_WEB_PAGE("read_web_page"),
    MOVE_PHOTOS("photos_move", true);

    companion object {
        internal fun fromKey(key: String): LiveTool? = entries.firstOrNull { it.key == key }
    }
}

enum class LivePhase { RUNNING, WAITING_APPROVAL, BLOCKED, FAILED, UNVERIFIED, OBSERVED, VERIFIED, CANCELLED }
enum class LiveEvidenceKind {
    TEXT_READ_BACK, PDF_STRUCTURE, DOCUMENT_STRUCTURE, LOCAL_TEXT_READ, DOCUMENT_EXTRACTED,
    WEB_TEXT_RETRIEVED, WEB_PARTIAL, PHOTO_DESTINATION
}
enum class LiveReason {
    APPROVAL_REQUIRED, APPROVAL_NOT_GRANTED, APPROVAL_PREVIEW_TOO_LARGE, OUTSIDE_SCOPE, TOOL_UNAVAILABLE, INVALID_INPUT,
    TOOL_ERROR, RECEIPT_MISSING, WEB_ACCESS_DENIED, WEB_TIMEOUT, WEB_UNAVAILABLE, CANCELLED, OUTCOME_UNKNOWN
}

data class LiveEvidence(
    val kind: LiveEvidenceKind,
    val bytes: Long? = null,
    val textCharacters: Int? = null,
    val httpStatus: Int? = null,
    /** A constrained leaf name for the active local workspace only, never a path. */
    val displayName: String? = null,
    val movedItems: Int? = null,
    val alreadyInDestination: Int? = null,
    val requestedItems: Int? = null,
    /** Public source host only. No path, port, user information or query is projected. */
    val webHost: String? = null,
    val webViaIndex: Boolean = false,
    /** True only for a typed receipt of independently checked document content. */
    val contentVerified: Boolean = false
)

data class LiveExecutionEvent(
    val turnId: String,
    val callId: String,
    val tool: LiveTool,
    val phase: LivePhase,
    val timestampMs: Long,
    val evidence: LiveEvidence? = null,
    val reason: LiveReason? = null
)

/** A local projection of one existing execution, not a dispatcher or approval store. */
class LiveExecutionJournal(
    turnId: String = UUID.randomUUID().toString(),
    private val clockMs: () -> Long = System::currentTimeMillis
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<LiveExecutionJournal> {
        const val MAX_VISIBLE_CALLS = 24
        private const val MAX_TRANSITIONS = 72
        private const val MAX_PROVIDER_ID_CHARS = 256
        private val safeTurnId = Regex("[A-Za-z0-9_-]{1,64}")
    }

    /** Call IDs visible in the workspace are local sequence numbers, not model text. */
    private val workspaceTurnId = turnId.takeIf(safeTurnId::matches) ?: UUID.randomUUID().toString()
    private data class Row(val event: LiveExecutionEvent, val receiptTarget: LiveReceiptTarget? = null)
    private val rows = linkedMapOf<String, Row>()
    private val transitions = ArrayDeque<LiveExecutionEvent>()
    private var sequence = 0L
    private val mutableEvents = MutableStateFlow<List<LiveExecutionEvent>>(emptyList())
    val events: StateFlow<List<LiveExecutionEvent>> = mutableEvents.asStateFlow()

    /** Every tool that is executing now, tracked in the workspace or not; the latest one is what Eagle is doing. */
    private val running = linkedMapOf<String, String>()
    private val mutableActivity = MutableStateFlow<String?>(null)
    val activity: StateFlow<String?> = mutableActivity.asStateFlow()

    private fun running(callId: String, toolName: String?) {
        if (toolName == null) running.remove(callId) else running[callId] = toolName
        mutableActivity.value = running.values.lastOrNull()
    }

    /** Historical transitions are bounded and local to this in-memory turn. */
    @Synchronized fun recentTransitions(): List<LiveExecutionEvent> = transitions.toList()

    @Synchronized fun waitingApproval(callId: String, toolName: String) {
        val tool = tracked(callId, toolName) ?: return
        if (rows.containsKey(callId)) return
        put(callId, tool, LivePhase.WAITING_APPROVAL, reason = LiveReason.APPROVAL_REQUIRED)
    }

    @Synchronized fun started(callId: String, toolName: String, arguments: JSONObject? = null) {
        running(callId, toolName)
        val tool = tracked(callId, toolName) ?: return
        val current = rows[callId]?.event?.phase
        if (current != null && current != LivePhase.WAITING_APPROVAL) return
        put(callId, tool, LivePhase.RUNNING, target = LiveToolReceipts.target(tool, arguments))
    }

    @Synchronized fun finished(callId: String, toolName: String, transportSuccess: Boolean, output: String,
                               actionStatus: org.ecangi.agent.iaaa.execution.StepVerifier.Status? = null) {
        running(callId, null)
        val tool = tracked(callId, toolName) ?: return
        val old = rows[callId]
        if (old != null && old.event.phase !in setOf(LivePhase.RUNNING, LivePhase.WAITING_APPROVAL)) return
        val decision = LiveToolReceipts.classify(tool, old?.event?.phase == LivePhase.RUNNING, old?.receiptTarget,
            transportSuccess, output)
        val finalDecision = if (!tool.writes || actionStatus == null || decision.phase == LivePhase.BLOCKED) decision else {
            when (actionStatus) {
                org.ecangi.agent.iaaa.execution.StepVerifier.Status.VERIFIED -> decision
                org.ecangi.agent.iaaa.execution.StepVerifier.Status.FAILED ->
                    LiveToolReceipts.Decision(LivePhase.FAILED, reason = LiveReason.TOOL_ERROR)
                org.ecangi.agent.iaaa.execution.StepVerifier.Status.PARTIAL,
                org.ecangi.agent.iaaa.execution.StepVerifier.Status.EXECUTED ->
                    decision.copy(phase = if (decision.evidence != null) LivePhase.OBSERVED else LivePhase.UNVERIFIED,
                        reason = decision.reason ?: LiveReason.OUTCOME_UNKNOWN)
                org.ecangi.agent.iaaa.execution.StepVerifier.Status.UNCONFIRMED ->
                    decision.copy(phase = LivePhase.UNVERIFIED, reason = decision.reason ?: LiveReason.RECEIPT_MISSING)
            }
        }
        put(callId, tool, finalDecision.phase, evidence = finalDecision.evidence, reason = finalDecision.reason)
    }

    /** An indexed page arrived with search results; Eagle never directly fetched it. */
    @Synchronized internal fun indexedWebExtract(callId: String, output: String) {
        val tool = tracked(callId, LiveTool.READ_WEB_PAGE.key) ?: return
        if (rows.containsKey(callId)) return
        val decision = LiveToolReceipts.classify(tool, true, null, true, output)
        val evidence = decision.evidence?.takeIf { it.webViaIndex } ?: return
        put(callId, tool, LivePhase.OBSERVED, evidence = evidence)
    }

    @Synchronized fun cancelled(callId: String, toolName: String) {
        running(callId, null)
        val tool = tracked(callId, toolName) ?: return
        val current = rows[callId]?.event?.phase ?: return
        when {
            current == LivePhase.RUNNING && tool.writes ->
                put(callId, tool, LivePhase.UNVERIFIED, reason = LiveReason.OUTCOME_UNKNOWN)
            current == LivePhase.RUNNING || current == LivePhase.WAITING_APPROVAL ->
                put(callId, tool, LivePhase.CANCELLED, reason = LiveReason.CANCELLED)
        }
    }

    /** Screen teardown can close any in-flight observation; it does not cancel or replay a tool. */
    @Synchronized fun endObservation() {
        rows.toList().forEach { (id, row) -> cancelled(id, row.event.tool.key) }
        running.clear()
        mutableActivity.value = null
    }

    private fun tracked(callId: String, key: String): LiveTool? {
        if (callId.isBlank() || callId.length > MAX_PROVIDER_ID_CHARS) return null
        val tool = LiveTool.fromKey(key) ?: return null
        if (rows[callId]?.event?.tool?.let { it != tool } == true) return null
        return tool
    }

    private fun put(
        providerId: String, tool: LiveTool, phase: LivePhase, target: LiveReceiptTarget? = null,
        evidence: LiveEvidence? = null, reason: LiveReason? = null
    ) {
        val localId = rows[providerId]?.event?.callId ?: (++sequence).toString()
        val event = LiveExecutionEvent(workspaceTurnId, localId, tool, phase, clockMs(), evidence, reason)
        rows[providerId] = Row(event, target)
        while (rows.size > MAX_VISIBLE_CALLS) rows.remove(rows.keys.first())
        transitions.addLast(event)
        while (transitions.size > MAX_TRANSITIONS) transitions.removeFirst()
        mutableEvents.value = rows.values.map { it.event }
    }
}
