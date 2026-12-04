package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.apps.ApprovalPreview
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** target: what the action touches (file, memory key, URL); preview: the full content the owner approves. */
data class PendingToolApproval(val id: String, val tool: String, val target: String, val preview: String)

/**
 * Approval is bound to a single pending tool call and cannot be inferred from chat text.
 * The dialog always shows exactly what will happen: the whole text to save, the memory entries to
 * delete (looked up before asking), or the full URL to open.
 */
class SessionToolApproval(
    private val toolLookup: (String) -> ApprovalPreview? = { null },
    private val describeForget: suspend (JSONObject) -> String = { "" },
    private val now: () -> Long = System::currentTimeMillis
) : ToolAuthorization {
    companion object {
        /** Writes and removals the owner did not ask for in his own words, and sending his data to a URL he did not write, show the exact text first. */
        val APPROVABLE = setOf("forget", "read_web_page", "remember", "save_to_file", "compose_message", "dial")
        const val PREVIEW_LIMIT = 20_000

        fun clip(text: String): String =
            if (text.length <= PREVIEW_LIMIT) text
            else text.take(PREVIEW_LIMIT) + "\n… (" + (text.length - PREVIEW_LIMIT) + " more characters)"

        /** Pure: what the dialog shows for a call; forgetText is the looked-up list for "forget". */
        fun describe(call: NativeToolCall, arguments: JSONObject, forgetText: String = "", preview: ApprovalPreview? = null): PendingToolApproval =
            if (preview != null) preview.preview(arguments).let { PendingToolApproval(call.id, call.name, it.target, it.text) }
            else
            when (call.name) {
                "save_to_file" -> PendingToolApproval(call.id, call.name, arguments.optString("filename"),
                    clip(arguments.optString("content")))
                "remember" -> PendingToolApproval(call.id, call.name, arguments.optString("key"),
                    clip(arguments.optString("value")))
                "read_web_page" -> PendingToolApproval(call.id, call.name, arguments.optString("url"), "")
                // The owner sees exactly who gets what, and by which app, before anything opens.
                "compose_message" -> PendingToolApproval(call.id, call.name,
                    arguments.optString("channel").ifBlank { "?" } + " → " + arguments.optString("to").ifBlank { "(you choose the contact)" },
                    clip(listOfNotNull(arguments.optString("subject").takeIf { it.isNotBlank() }, arguments.optString("text")).joinToString("\n\n")))
                "dial" -> PendingToolApproval(call.id, call.name, arguments.optString("number"), "")
                else -> PendingToolApproval(call.id, call.name,
                    arguments.optString("id").ifBlank { arguments.optString("key") }, clip(forgetText))
            }
    }

    private val mutex = Mutex()
    private var waiting: Pair<String, CompletableDeferred<Boolean>>? = null
    private var waitingSince = 0L
    private val mutablePending = MutableStateFlow<PendingToolApproval?>(null)
    val pending: StateFlow<PendingToolApproval?> = mutablePending

    override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
        val preview = toolLookup(call.name)
        if (call.name !in APPROVABLE && preview == null) return false
        // A message or call the gate would refuse (he did not ask for it, Stop, nobody present) is never shown to him.
        if (call.name in org.ecangi.agent.iaaa.phone.PhoneModule.ASK_FIRST &&
            !org.ecangi.agent.iaaa.governance.ActionGate.decideNow(call.name).allowed) return false
        val forgetText = if (call.name == "forget") describeForget(arguments) else ""
        val description = describe(call, arguments, forgetText, preview)
        val deferred = CompletableDeferred<Boolean>()
        mutex.withLock {
            if (waiting != null) return false
            waiting = call.id to deferred
            waitingSince = now()
            mutablePending.value = description
        }
        return try {
            deferred.await()
        } finally {
            mutex.withLock {
                if (waiting?.first == call.id) {
                    waiting = null
                    mutablePending.value = null
                }
            }
        }
    }

    fun decide(id: String, approved: Boolean) {
        val current = waiting
        // Audit F-S02: a decision after the same time limit as saved approvals is a refusal.
        if (current?.first == id) current.second.complete(approved && org.ecangi.agent.iaaa.execution.ExecutionPolicy.approvalInTime(waitingSince, now()))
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
