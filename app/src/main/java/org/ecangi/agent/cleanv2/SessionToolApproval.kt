package org.ecangi.agent.cleanv2

import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.AbstractLongTimeSource
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.apps.ApprovalPreview
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.photos.PhotoVisionApproval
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
class SessionToolApproval internal constructor(
    private val clock: TimeSource,
    private val toolLookup: (String) -> ApprovalPreview?,
    private val describeForget: suspend (JSONObject) -> String
) : ToolAuthorization {
    constructor(
        toolLookup: (String) -> ApprovalPreview? = { null },
        describeForget: suspend (JSONObject) -> String = { "" }
    ) : this(TimeSource.Monotonic, toolLookup, describeForget)

    companion object {
        val APPROVABLE = setOf("save_to_file", "forget", "remember", "read_web_page", "web_search", PhotoVisionApproval.TOOL)
        const val PREVIEW_LIMIT = 20_000
        private const val APPROVAL_LIFETIME_MS = 5 * 60_000L

        internal fun forChat(memory: org.ecangi.agent.iaaa.SovereignMemory): SessionToolApproval =
            SessionToolApproval(AndroidElapsedClock, { org.ecangi.agent.iaaa.documents.DocumentsModule.approvalPreview(it) }) { args ->
                forgetPreview(memory, args)
            }

        // Unlike Android's uptime, elapsedRealtime also advances while the device sleeps.
        private object AndroidElapsedClock : AbstractLongTimeSource(DurationUnit.MILLISECONDS) {
            override fun read(): Long = android.os.SystemClock.elapsedRealtime()
        }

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
                PhotoVisionApproval.TOOL -> PendingToolApproval(call.id, call.name, PhotoVisionApproval.DESTINATION,
                    "إرسال صور خاصة للتحليل / Upload private photos for analysis\n" +
                        arguments.getJSONArray("photos").toString(2) + "\n\n" + arguments.getString("prompt") +
                        "\n\nSHA-256: " + arguments.getString("payload_sha256"))
                "web_search" -> PendingToolApproval(call.id, call.name, "Tavily / DuckDuckGo / Wikipedia",
                    org.ecangi.agent.iaaa.governance.OutboundPolicy.forSearch(arguments.optString("query").trim()))
                "read_web_page" -> PendingToolApproval(call.id, call.name, arguments.optString("url"), "")
                else -> PendingToolApproval(call.id, call.name,
                    arguments.optString("id").ifBlank { arguments.optString("key") }, clip(forgetText))
            }
    }

    private val mutex = Mutex()
    private data class Waiting(val id: String, val deadline: TimeMark, val decision: CompletableDeferred<Boolean>)
    private val waiting = AtomicReference<Waiting?>(null)
    private val mutablePending = MutableStateFlow<PendingToolApproval?>(null)
    val pending: StateFlow<PendingToolApproval?> = mutablePending

    override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean = refusalCode(call, arguments) == null

    override suspend fun refusalCode(call: NativeToolCall, arguments: JSONObject): String? {
        val preview = toolLookup(call.name)
        if (call.name !in APPROVABLE && preview == null) return "APPROVAL_REQUIRED_OR_DENIED"
        if (call.name == "web_search" && (arguments.length() != 1 ||
                org.ecangi.agent.iaaa.governance.OutboundPolicy.forSearch(arguments.optString("query").trim()).length !in 2..200))
            return "APPROVAL_REQUIRED_OR_DENIED"
        val before = arguments.toString()
        val forgetText = if (call.name == "forget") describeForget(arguments) else ""
        // The bounded preview helper can be used for display, but never for consenting to unseen content.
        val fullBuiltIn = when (call.name) {
            "save_to_file" -> arguments.optString("content")
            "remember" -> arguments.optString("value")
            "forget" -> forgetText
            else -> ""
        }
        if (fullBuiltIn.length > PREVIEW_LIMIT) return "APPROVAL_PREVIEW_TOO_LARGE"
        val full = describe(call, arguments, forgetText, preview)
        if (full.target.length > PREVIEW_LIMIT || full.preview.length > PREVIEW_LIMIT) return "APPROVAL_PREVIEW_TOO_LARGE"
        val description = full.copy(id = UUID.randomUUID().toString())
        val request = mutex.withLock {
            if (waiting.get() != null || before != arguments.toString()) return "APPROVAL_REQUIRED_OR_DENIED"
            Waiting(description.id, clock.markNow() + APPROVAL_LIFETIME_MS.milliseconds, CompletableDeferred())
                .also {
                    waiting.set(it)
                    mutablePending.value = description
                }
        }
        val decision = try {
            withTimeoutOrNull(APPROVAL_LIFETIME_MS) { request.decision.await() }
        } finally {
            // Cleanup remains mandatory even if the caller was cancelled during a decision.
            request.decision.cancel()
            withContext(NonCancellable) {
                mutex.withLock {
                    if (waiting.compareAndSet(request, null)) mutablePending.value = null
                }
            }
        }
        // A delayed timer or queued response must not grant authority after the deadline.
        coroutineContext.ensureActive()
        return if (decision == true && !request.deadline.hasPassedNow() && before == arguments.toString())
            null else "APPROVAL_REQUIRED_OR_DENIED"
    }

    fun decide(id: String, approved: Boolean) {
        val current = waiting.get()
        if (current?.id == id) current.decision.complete(approved && !current.deadline.hasPassedNow())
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
