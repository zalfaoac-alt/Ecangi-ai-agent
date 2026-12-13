package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.ToolPermission
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** A native-only session purpose; no user, provider, or tool argument can create it. */
internal object SelfCheckBoundary {
    const val PURPOSE = "selfcheck"
    const val AUDIT_ID = "self_audit_id"
    fun effectsBlocked(context: CoroutineContext, boundAuditId: String? = null): Boolean =
        boundAuditId != null || context[Key] != null
    object Key : CoroutineContext.Key<Session>
    class Session(val mode: AuditRunPolicy.Mode = AuditRunPolicy.Mode.FIXTURE, val paid: AuditPaidCalls? = null) :
        AbstractCoroutineContextElement(Key) {
        init { require((mode == AuditRunPolicy.Mode.LIVE) == (paid != null)) }
        val auditId: String = java.util.UUID.randomUUID().toString()
    }

    // Exact audited native tools only. A new name or a nominal READ_ONLY flag cannot grant access.
    private val coreReads = setOf("get_time", "arithmetic", "web_search", "read_web_page", "recall",
        "selfcheck_read_fixture", "selfcheck_read_settings")
    private val gmailReads = setOf("gmail_list", "gmail_open")
    const val BLOCKED = "SELFCHECK_EFFECT_BLOCKED"

    fun allowed(context: CoroutineContext, name: String, permission: ToolPermission): Boolean =
        context[Key] == null || (name in coreReads && permission == ToolPermission.READ_ONLY) ||
            (name in gmailReads && permission == ToolPermission.NATIVE_PAYLOAD_APPROVAL)
}
