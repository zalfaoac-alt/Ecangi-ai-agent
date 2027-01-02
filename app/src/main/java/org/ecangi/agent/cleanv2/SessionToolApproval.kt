package org.ecangi.agent.cleanv2

import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.cleanv2.components.ownerWords
import org.ecangi.agent.iaaa.apps.ApprovalPreview
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.council.CouncilModule
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.photos.PhotoVisionApproval
import org.ecangi.agent.iaaa.tools.PdfVisionConsent
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** target: what the action touches (file, memory key, URL); preview: the full content the owner approves. */
data class PendingToolApproval(val id: String, val tool: String, val target: String, val preview: String,
                               val connector: ConnectorReview? = null,
                               /** What had been read from outside before this act, which he had not ordered himself. */
                               val after: List<String> = emptyList())

data class ConnectorSelection(val account: String, val remember: Boolean)
data class ConnectorReview(
    val accounts: List<Pair<String, String>>, val strict: Boolean, val allowRemember: Boolean,
    val submit: (account: String, remember: Boolean) -> Unit
)

/**
 * Approval is bound to a single pending tool call and cannot be inferred from chat text. He gives it on the card, by
 * touch or by voice; nothing has to be typed (his rule of 1 Jan 2027).
 * The dialog always shows exactly what will happen: the whole text to save, the memory entries to
 * delete (looked up before asking), or the full URL to open.
 */
open class SessionToolApproval(
    private val toolLookup: (String) -> ApprovalPreview? = { null },
    private val describeForget: suspend (JSONObject) -> String = { "" }
) : ToolAuthorization {
    companion object {
        val APPROVABLE = setOf("save_to_file", "forget", "remember", "read_web_page", "web_search",
            PhotoVisionApproval.TOOL, PdfVisionConsent.TOOL,
            OtherProjectConsent.TOOL, OtherProjectConsent.ALL,
            "mcp_act", "mcp_add_server", "mcp_read", "mcp_discover", "council_ask", "tool_find")
        const val PREVIEW_LIMIT = 20_000

        fun clip(text: String): String =
            if (text.length <= PREVIEW_LIMIT) text
            else text.take(PREVIEW_LIMIT) + "\n… (" + tr("بقي %s حرف", text.length - PREVIEW_LIMIT) + ")"

        /** Pure: what the dialog shows for a call; forgetText is the looked-up list for "forget". */
        fun describe(call: NativeToolCall, arguments: JSONObject, forgetText: String = "", preview: ApprovalPreview? =
            null): PendingToolApproval =
            if (preview != null) preview.preview(arguments).let {
                PendingToolApproval(call.id, call.name, it.target, it.text) }
            else
            when (call.name) {
                "save_to_file" -> PendingToolApproval(call.id, call.name, arguments.optString("filename"),
                    clip(arguments.optString("content")))
                "remember" -> PendingToolApproval(call.id, call.name, arguments.optString("key"),
                    clip(arguments.optString("value")))
                PdfVisionConsent.TOOL -> PendingToolApproval(call.id, call.name, PdfVisionConsent.SERVICE,
                    arguments.getString("file") + "\n" + arguments.getInt("page_count").toString())
                OtherProjectConsent.ALL -> PendingToolApproval(call.id, call.name, tr("محادثاتك ومشاريعك كلها"), "")
                OtherProjectConsent.TOOL -> PendingToolApproval(call.id, call.name, arguments.getString("file"),
                    OtherProjectConsent.words(arguments))
                PhotoVisionApproval.TOOL -> PendingToolApproval(call.id, call.name, PhotoVisionApproval.DESTINATION,
                    PhotoVisionApproval.words(arguments))
                "web_search" -> PendingToolApproval(call.id, call.name, "Tavily / Exa / DuckDuckGo / Wikipedia",
                    org.ecangi.agent.iaaa.governance.OutboundPolicy.forSearch(arguments.optString("query").trim()))
                "read_web_page" -> PendingToolApproval(call.id, call.name, arguments.optString("url"), "")
                // What leaves the phone, shown whole: the exact server, tool and input. That the tool is still the one
                // he knows is checked by the program, so its fingerprint is no line for him to read.
                "mcp_act", "mcp_read" -> PendingToolApproval(call.id, call.name, "",
                    org.ecangi.agent.iaaa.mcp.McpCardFacts.lines(
                        arguments.optString("server"), arguments.optString("tool")) +
                        ((arguments.opt("arguments") as? JSONObject)?.let { tr("ما يُرسَل:") + "\n" + ownerWords(it) }
                            ?: tr("المدخلات غير صالحة: لن يُرسل شيء.")))
                "mcp_add_server" -> PendingToolApproval(call.id, call.name, arguments.optString("url"),
                    arguments.optString("name"))
                "mcp_discover" -> PendingToolApproval(call.id, call.name, "registry.modelcontextprotocol.io",
                    org.ecangi.agent.iaaa.governance.OutboundPolicy.clean(arguments.optString("query")).trim().take(80))
                "tool_find" -> PendingToolApproval(call.id, call.name, "Composio + registry.modelcontextprotocol.io",
                    org.ecangi.agent.iaaa.orchestra.ToolRequest.outgoing(arguments))
                "council_ask" -> PendingToolApproval(call.id, call.name, "DeepSeek + Gemini",
                    CouncilModule.cleaned(arguments) ?: tr("المدخلات غير صالحة: لن يُرسل شيء."))
                "forget" -> PendingToolApproval(call.id, call.name,
                    arguments.optString("id").ifBlank { arguments.optString("key") }, clip(forgetText))
                "controlled_improvement" -> PendingToolApproval(call.id, call.name, "", "")
                // Owner protocol: any classified action shows exactly what it will do (all its arguments).
                else -> PendingToolApproval(call.id, call.name, call.name, clip(arguments.toString(2)))
            }
    }

    private val mutex = Mutex()
    private data class Decision(val allowed: Boolean, val connector: ConnectorSelection? = null)
    private data class Waiting(val id: String, val connectorOnly: Boolean, val decision: CompletableDeferred<Decision>)
    private val waiting = AtomicReference<Waiting?>(null)
    private val mutablePending = MutableStateFlow<PendingToolApproval?>(null)
    val pending: StateFlow<PendingToolApproval?> = mutablePending

    override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean = refusalCode(
        call, arguments) == null

    override suspend fun refusalCode(call: NativeToolCall, arguments: JSONObject): String? {
        val preview = toolLookup(call.name)
        if (call.name !in APPROVABLE && preview == null && !org.ecangi.agent.iaaa.governance.ApprovalPolicy.confirmable(
            call.name) &&
            (org.ecangi.agent.iaaa.governance.ApprovalPolicy.refused(call.name) ||
                org.ecangi.agent.iaaa.governance.ActionGate.knows(call.name))) return "APPROVAL_REQUIRED_OR_DENIED"
        if (call.name == "web_search" && (arguments.length() != 1 ||
                org.ecangi.agent.iaaa.governance.OutboundPolicy.forSearch(arguments.optString("query").trim())
                    .length !in 2..200))
            return "APPROVAL_REQUIRED_OR_DENIED"
        val before = arguments.toString()
        val forgetText = if (call.name == "forget") describeForget(arguments) else ""
        // The bounded preview helper can be used for display, but never for consenting to unseen content.
        val fullBuiltIn = when (call.name) {
            "save_to_file" -> arguments.optString("content")
            "remember" -> arguments.optString("value")
            "forget" -> forgetText
            "advanced_reason" -> kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]
                ?.text.orEmpty()
            else -> ""
        }
        if (fullBuiltIn.length > PREVIEW_LIMIT) return "APPROVAL_PREVIEW_TOO_LARGE"
        if (call.name == "advanced_reason" && (fullBuiltIn.isBlank() ||
                org.ecangi.agent.iaaa.deepmemory.SecretFilter.isSecret(
                    fullBuiltIn))) return "APPROVAL_REQUIRED_OR_DENIED"
        val described = describe(call, arguments, forgetText, preview)
        val shown = if (call.name == "advanced_reason") described.copy(target = "", preview = fullBuiltIn) else
            described
        val full = OutboundProvenance.outgoing(call.name, arguments)?.takeIf { OutboundProvenance.applies(call.name) }
            ?.let { text -> shown.copy(preview = OutboundProvenance.note(text,
                kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]) + "\n\n" +
                    shown.preview) }
            ?: shown
        if (full.target.length > PREVIEW_LIMIT ||
            full.preview.length > PREVIEW_LIMIT) return "APPROVAL_PREVIEW_TOO_LARGE"
        val description = full.copy(id = UUID.randomUUID().toString(),
            after = coroutineContext[org.ecangi.agent.iaaa.actions.ActionTrail]?.after.orEmpty())
        val decision = ask(description) { before == arguments.toString() } ?: return "APPROVAL_REQUIRED_OR_DENIED"
        return if (!decision.allowed) org.ecangi.agent.iaaa.governance.ApprovalPolicy.DENIED_BY_OWNER
            else if (before == arguments.toString() && stillWhatHeSaw(call, arguments, forgetText)) null
            else "APPROVAL_REQUIRED_OR_DENIED"
    }

    /** He agreed to delete the entries he was shown: one added or changed while he read is not among them. */
    private suspend fun stillWhatHeSaw(call: NativeToolCall, arguments: JSONObject, shown: String): Boolean =
        call.name != "forget" || describeForget(arguments) == shown

    internal open suspend fun confirmConnector(
        app: String, preview: String, accounts: List<Pair<String, String>>, strict: Boolean, allowRemember: Boolean
    ): ConnectorSelection? {
        if (preview.length > PREVIEW_LIMIT || accounts.isEmpty() ||
            accounts.map { it.first }.distinct().size != accounts.size) return null
        val id = UUID.randomUUID().toString()
        val input = ConnectorReview(accounts, strict, allowRemember && !strict) { account, remember ->
            val active = waiting.get()
            if (active?.id == id && active.connectorOnly && accounts.any { it.first == account } &&
                (!remember || (allowRemember && !strict)))
                active.decision.complete(Decision(true, ConnectorSelection(account, remember)))
        }
        return withTimeoutOrNull(60_000) {
            ask(PendingToolApproval(id, "composio_execute", app, preview, input,
                coroutineContext[org.ecangi.agent.iaaa.actions.ActionTrail]?.after.orEmpty())) { true }?.connector
        }
    }

    private suspend fun ask(description: PendingToolApproval, stillValid: () -> Boolean): Decision? {
        coroutineContext[org.ecangi.agent.iaaa.orchestra.OrchestraTurn]?.waitedForOwner()
        val request = Waiting(description.id, description.connector != null, CompletableDeferred())
        mutex.withLock {
            if (waiting.get() != null || !stillValid()) return null
            waiting.set(request)
            mutablePending.value = description
        }
        return try {
            request.decision.await().also { answer ->
                coroutineContext.ensureActive()
                if (answer.allowed) coroutineContext[org.ecangi.agent.iaaa.actions.ActionTrail]?.approved(
                    description.connector?.accounts?.firstOrNull { it.first == answer.connector?.account }?.second)
            }
        } finally {
            request.decision.cancel()
            withContext(NonCancellable) {
                mutex.withLock {
                    if (waiting.compareAndSet(request, null)) mutablePending.value = null
                }
            }
        }
    }

    fun decide(id: String, approved: Boolean) {
        val current = waiting.get()
        if (current?.id == id && (!approved || !current.connectorOnly))
            current.decision.complete(Decision(approved))
    }
}

/** What "forget" would delete, looked up with the same rule as ForgetNativeTool (id first, else key). */
internal suspend fun forgetPreview(memory: org.ecangi.agent.iaaa.SovereignMemory, arguments: JSONObject): String {
    val id = arguments.optString("id", "").trim()
    val key = arguments.optString("key", "").trim()
    val matches = memory.recallAll().filter {
        if (id.isNotBlank()) it.id == id else key.isNotBlank() && it.key == key
    }
    return if (matches.isEmpty()) tr("لا شيء بهذا الاسم في الذاكرة، فلن يُحذف شيء.")
    else matches.joinToString("\n") { "• " + it.key + ": " + it.value } + "\n(" + tr("العدد: %s", matches.size) + ")"
}
