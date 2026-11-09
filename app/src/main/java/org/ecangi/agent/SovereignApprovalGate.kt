package org.ecangi.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class ApprovalRequest(val id: String, val tool: String, val destination: String, val content: String)
enum class RiskLevel { LOW_RISK, HIGH_RISK }
interface SovereignLocalTool : LocalAgentTool { val riskLevel: RiskLevel }

/** A pending approval exists only in memory. Process death always denies; never auto-resume an SMS. */
object SovereignApprovalGate {
    private val mutex = Mutex()
    private val pending = MutableStateFlow<ApprovalRequest?>(null)
    val requests = pending.asStateFlow()
    private var decision: CompletableDeferred<Boolean>? = null

    suspend fun await(tool: String, destination: String, content: String): Boolean =
        mutex.withLock {
            val waiter = CompletableDeferred<Boolean>()
            val request = ApprovalRequest(UUID.randomUUID().toString(), tool, destination, content)
            decision = waiter
            pending.value = request
            try { withTimeoutOrNull(60_000L) { waiter.await() } ?: false } finally {
                pending.value = null
                decision = null
            }
        }

    /** A persisted approval is valid only for the live execution that created it.
     * After process death, the plan is displayed but never executed automatically. */
    suspend fun awaitPersisted(planId: String, dao: SovereignDao): Boolean {
        val waiter = CompletableDeferred<Boolean>()
        return try {
            val approved = withTimeoutOrNull(60_000L) {
                dao.pendingApprovalFlow().first { it?.taskId != planId }
                dao.approvalPlan(planId)?.status == "APPROVED"
            } == true
            if (!approved) dao.transitionApproval(planId, "WAITING_FOR_APPROVAL", "EXPIRED")
            approved
        } finally { waiter.cancel() }
    }

    fun respond(id: String, approved: Boolean) {
        if (pending.value?.id == id) decision?.complete(approved)
    }
    fun denyPending() { decision?.complete(false) }
}
