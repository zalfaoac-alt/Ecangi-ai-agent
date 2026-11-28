package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.RunPolicy
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.json.JSONObject

/** Observes the existing authorization adapter and correlates it with completed records from the same turn. */
internal class VoiceApprovalAudit private constructor(
    private val delegate: ToolAuthorization,
    private val required: Set<String>,
    private val auditMissing: () -> Unit
) : ToolAuthorization {
    constructor(context: Context, delegate: ToolAuthorization, prompt: String) : this(
        delegate,
        requiredTools(context, prompt),
        { VoiceDiagnostics.report(context, VoiceDiagnostics.Event.APPROVAL_PROOF) }
    )

    private val confirmed = mutableSetOf<Pair<String, String>>()
    private val refused = mutableSetOf<Pair<String, String>>()

    override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
        val allowed = delegate.approved(call, arguments)
        val key = call.id to call.name
        if (allowed) confirmed += key else refused += key
        return allowed
    }

    fun detect(records: List<ToolExecutionRecord>): Boolean {
        val missing = records.any { record ->
            val key = record.id to record.name
            record.success && !ActionGate.isRefusal(record.output) &&
                missingProof(record.name in required, key in confirmed, key in refused)
        }
        if (missing) auditMissing()
        return missing
    }

    companion object {
        private fun requiredTools(context: Context, prompt: String): Set<String> {
            val moduleTools = ModuleRegistry.forApp(context).enabledTools()
                .filter { it.permission == ToolPermission.APPROVAL_REQUIRED }.map { it.tool.definition.name }
            val policy = RunPolicy(prompt)
            return (moduleTools + setOf("save_to_file", "remember", "forget")).filterNot(policy::autoApproves).toSet()
        }

        internal fun missingProof(required: Boolean, confirmed: Boolean, refused: Boolean) =
            refused || (required && !confirmed)
    }
}
