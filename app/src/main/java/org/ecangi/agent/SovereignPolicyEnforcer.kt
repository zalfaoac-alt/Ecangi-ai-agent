package org.ecangi.agent

import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Fail-closed, single-use, exact-action authorization.
 * No arbitrary tool can authorize itself. Approval records are process-local and expire.
 */
object SovereignPolicyEnforcer {
    private data class Grant(val tool: String, val destination: String, val content: String,
                             val expiresAt: Long)
    private val grants = ConcurrentHashMap<String, Grant>()
    private val restricted = setOf("contacts_read", "send_sms", "send_email", "place_call", "make_call", "external_contact", "web_post", "web_message", "web_form_submit", "social_publish")
    private val forbidden = setOf("banking", "payment", "financial_account", "transfer_money", "sign_legal")
    fun requiresApproval(tool: String): Boolean = tool in restricted
    fun checkRegisteredTool(tool: LocalAgentTool) {
        if (tool.name in forbidden) error("SOVEREIGN_DENIED: prohibited")
        if (tool.name in restricted) {
            check(tool is SovereignLocalTool && tool.riskLevel == RiskLevel.HIGH_RISK) {
                "SOVEREIGN_DENIED: high-risk tool not protected"
            }
        } else if (tool is SovereignLocalTool && tool.riskLevel == RiskLevel.HIGH_RISK) {
            error("SOVEREIGN_DENIED: unclassified high-risk tool")
        }
    }
    fun checkAllowed(tool: String) {
        require(tool !in forbidden) { "SOVEREIGN_DENIED: prohibited action" }
        require(tool !in restricted) { "SOVEREIGN_DENIED: approval required" }
    }
    /** Called only after the user approves the exact request in SovereignApprovalGate. */
    internal fun recordApproved(tool: String, destination: String, content: String): String {
        require(tool in restricted) { "Not an approvable action" }
        require(destination.isNotBlank() && content.isNotBlank())
        val token = UUID.randomUUID().toString()
        grants[token] = Grant(tool, destination, content, System.currentTimeMillis() + 60000)
        return token
    }
    /** Atomic single-use consumption prevents replay and rejects modified arguments. */
    fun consume(token: String, tool: String, destination: String, content: String): Boolean {
        val grant = grants.remove(token) ?: return false
        return grant.tool == tool && grant.destination == destination &&
            grant.content == content && System.currentTimeMillis() <= grant.expiresAt
    }
    internal fun expireForTest(token: String) { grants.computeIfPresent(token) { _, g -> g.copy(expiresAt = 0L) } }
    fun clear() = grants.clear()
    fun validateInvocation(tool: String, input: String) {
        if (tool in forbidden) error("SOVEREIGN_DENIED: prohibited")
        if (tool in restricted) {
            val args = JSONObject(input)
            val token = args.optString("_sovereignApprovalToken")
            val destination = args.optString("destination")
            val content = if (tool == "make_call") "CALL:" + destination else args.optString("message")
            check(consume(token, tool, destination, content)) { "SOVEREIGN_DENIED: invalid approval" }
        }
    }
}
