package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.apps.ApprovalPreview
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.json.JSONObject
import kotlinx.coroutines.flow.StateFlow
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.governance.ApprovalScope
import org.ecangi.agent.iaaa.governance.ScopedApprovalSlot
import org.ecangi.agent.iaaa.governance.approvalElapsedMillis
import org.ecangi.agent.iaaa.governance.approvalFingerprint
import org.ecangi.agent.iaaa.phone.PhoneModule
import java.util.UUID

/** target: what the action touches (file, memory key, URL); preview: the full content the owner approves. */
data class PendingToolApproval(val id: String, val tool: String, val target: String, val preview: String,
                               val previewComplete: Boolean = false)

/**
 * Approval is bound to a single pending tool call and cannot be inferred from chat text.
 * The dialog always shows exactly what will happen: the whole text to save, the memory entries to
 * delete (looked up before asking), or the full URL to open.
 */
class SessionToolApproval(
    private val toolLookup: (String) -> ApprovalPreview? = { null },
    private val describeForget: suspend (JSONObject) -> String = { "" },
    now: () -> Long = ::approvalElapsedMillis
) : ToolAuthorization {
    companion object {
        /** Writes and removals the owner did not ask for in his own words, and sending his data to a URL he did not write, show the exact text first. */
        val APPROVABLE = setOf("forget", "read_web_page", "remember", "save_to_file", "compose_message", "dial")
        const val PREVIEW_LIMIT = 20_000

        fun clip(text: String): String =
            if (text.length <= PREVIEW_LIMIT) text
            else text.take(PREVIEW_LIMIT) + "\n… (" + (text.length - PREVIEW_LIMIT) + " more characters)"

        private fun messageText(arguments: JSONObject): String =
            listOfNotNull(arguments.optString("subject").takeIf { it.isNotBlank() }, arguments.optString("text")).joinToString("\n\n")

        /** Refuse built-in prompts whose approval would apply to material the owner didn't see. */
        internal fun hasFullBuiltInPreview(tool: String, arguments: JSONObject, forgetText: String): Boolean =
            when (tool) {
                "save_to_file" -> arguments.optString("content").length <= PREVIEW_LIMIT
                "remember" -> arguments.optString("value").length <= PREVIEW_LIMIT
                "forget" -> forgetText.length <= PREVIEW_LIMIT
                "compose_message" -> messageText(arguments).length <= PREVIEW_LIMIT
                "create_document" -> arguments.optString("title").length <= 120 &&
                    arguments.optString("format").length <= 12 &&
                    (arguments.optJSONObject("content")?.toString(2)?.length ?: 0) <= PREVIEW_LIMIT
                else -> true
            }

        /** Pure: what the dialog shows for a call; forgetText is the looked-up list for "forget". */
        fun describe(call: NativeToolCall, arguments: JSONObject, forgetText: String = "", preview: ApprovalPreview? = null): PendingToolApproval {
            val complete = hasFullBuiltInPreview(call.name, arguments, forgetText)
            val card = if (preview != null) preview.preview(arguments).let { PendingToolApproval(call.id, call.name, it.target, it.text) }
            else when (call.name) {
                "save_to_file" -> PendingToolApproval(call.id, call.name, arguments.optString("filename"),
                    clip(arguments.optString("content")))
                "remember" -> PendingToolApproval(call.id, call.name, arguments.optString("key"),
                    clip(arguments.optString("value")))
                "read_web_page" -> PendingToolApproval(call.id, call.name, arguments.optString("url"), "")
                // The owner sees exactly who gets what, and by which app, before anything opens.
                "compose_message" -> PendingToolApproval(call.id, call.name,
                    arguments.optString("channel").ifBlank { "?" } + " → " + arguments.optString("to").ifBlank { "(you choose the contact)" },
                    clip(messageText(arguments)))
                "dial" -> PendingToolApproval(call.id, call.name, arguments.optString("number"), "")
                else -> PendingToolApproval(call.id, call.name,
                    arguments.optString("id").ifBlank { arguments.optString("key") }, clip(forgetText))
            }
            return card.copy(previewComplete = complete && card.preview.length <= PREVIEW_LIMIT)
        }
    }

    private val approval = ScopedApprovalSlot<String, PendingToolApproval>(now, ExecutionPolicy.PER_OPERATION_VALID_MS)
    val pending: StateFlow<PendingToolApproval?> = approval.pending

    override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
        val preview = toolLookup(call.name)
        if (call.name !in APPROVABLE && preview == null) return false
        val outward = call.name in PhoneModule.ASK_FIRST
        // A call whose policy would refuse it never receives an approval card.
        if (outward && !ActionGate.decideNow(call.name).allowed) return false

        // Only this immutable snapshot is previewed. The provider call ID is correlation, never a UI approval ID.
        val exact = arguments.toString()
        val snapshot = JSONObject(exact)
        val forgetText = if (call.name == "forget") describeForget(JSONObject(exact)) else ""
        val localId = UUID.randomUUID().toString()
        val scope = ApprovalScope.ToolCall(call.id, call.name, approvalFingerprint(exact))
        val description = describe(call, snapshot, forgetText, preview).copy(id = localId)
        if (!description.previewComplete) return false
        val granted = approval.request(localId, scope, description) ?: return false
        if (granted.scope != scope) return false
        if (call.name == "forget" && forgetText != describeForget(JSONObject(exact))) return false
        return approval.isFresh(granted) && approvalFingerprint(arguments.toString()) == scope.argumentDigest &&
            (!outward || ActionGate.decideNow(call.name).allowed)
    }

    fun decide(id: String, approved: Boolean) {
        approval.decide(id, approved)
    }

}

/** What "forget" would delete, looked up with the same rule as ForgetNativeTool (id first, else key). */
internal suspend fun forgetPreview(memory: org.ecangi.agent.iaaa.SovereignMemory, arguments: JSONObject): String {
    val id = arguments.optString("id", "").trim()
    val key = arguments.optString("key", "").trim()
    val matches = memory.recallAll().filter {
        if (id.isNotBlank()) it.id == id else key.isNotBlank() && it.key == key
    }
    return if (matches.isEmpty()) "No matching entry; nothing will be deleted."
    else matches.joinToString("\n") { "• " + it.key + ": " + it.value } + "\n(" + matches.size + " entries)"
}
