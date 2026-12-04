package org.ecangi.agent.voice.live

import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.governance.ApprovalScope
import org.ecangi.agent.iaaa.governance.ScopedApprovalSlot
import org.ecangi.agent.iaaa.governance.approvalElapsedMillis
import org.ecangi.agent.iaaa.governance.approvalFingerprint
import java.util.concurrent.atomic.AtomicLong

internal data class LiveSessionState(val active: Boolean = false, val status: String = "",
    val metrics: String = "", val transcript: String = "", val taskSummary: String = "",
    val voiceName: String? = null, val phase: LiveReadiness.Phase? = null, val connectionLost: Boolean = false)

/** Only the exact pending local dialog can authorize a request. */
internal class LiveApprovalQueue(now: () -> Long = ::approvalElapsedMillis) {
    data class Request(val id: Long, val title: String, val message: String, val positive: String)

    // The Android notification also checks its service-session URI; numeric request IDs do not repeat in a process.
    private companion object { val ids = AtomicLong() }
    private val approval = ScopedApprovalSlot<Long, Request>(now, ExecutionPolicy.PER_OPERATION_VALID_MS)
    val pending = approval.pending

    suspend fun request(title: String, message: String, positive: String): Boolean {
        val request = Request(ids.incrementAndGet(), title, message, positive)
        val scope = ApprovalScope.VoiceDialog(approvalFingerprint(title, message, positive))
        return approval.request(request.id, scope, request)?.scope == scope
    }

    fun decide(id: Long, allowed: Boolean): Boolean = approval.decide(id, allowed)
    fun cancel() = approval.cancel()
}
