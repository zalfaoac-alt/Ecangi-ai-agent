package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class PendingToolApproval(val id: String, val tool: String, val filename: String, val preview: String)

/** Approval is bound to a single pending tool call and cannot be inferred from chat text. */
class SessionToolApproval(private val allowedPluginIds: Set<String> = emptySet()) : ToolAuthorization {
    private val mutex = Mutex()
    private var waiting: Pair<String, CompletableDeferred<Boolean>>? = null
    private val mutablePending = MutableStateFlow<PendingToolApproval?>(null)
    val pending: StateFlow<PendingToolApproval?> = mutablePending

    override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
        if (call.name != "save_to_file" && call.name != "delete_saved_file" && call.name != "remember_approved_fact" && call.name != "create_authorized_subfolder" && call.name != "export_local_document" && call.name !in allowedPluginIds) return false
        val deferred = CompletableDeferred<Boolean>()
        mutex.withLock {
            if (waiting != null) return false
            waiting = call.id to deferred
            mutablePending.value = PendingToolApproval(
                call.id, call.name, arguments.optString("filename"),
                when (call.name) {
                    "delete_saved_file" -> "Permanently delete this Ignacio-generated file?"
                    "save_to_file" -> arguments.optString("content").take(500)
                    "create_authorized_subfolder" -> "Create folder in your selected Android folder? Name: ${arguments.optString("name").take(100)}"
                    "remember_approved_fact" -> "Store confirmed fact permanently? Key: ${arguments.optString("key").take(120)}; value: ${arguments.optString("value").take(600)}"
                    "export_local_document" -> "Create local ${arguments.optString("format")} file with title ${arguments.optString("title").take(80)}? Content preview: ${arguments.optString("content").take(320)}"
                    "read_active_screen_tree" -> "Read visible screen labels once and send them to the configured AI provider for analysis? Password/editable fields are redacted. No taps, typing or background capture."
                    else -> "Plugin requests explicit permission: ${call.name}. Arguments: ${arguments.toString().take(350)}"
                })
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
        if (current?.first == id) current.second.complete(approved)
    }
}
