package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject

/** Virtual proposals map to existing guarded native tools; they never execute a tool themselves. */
internal object GmailIntentExecution {
    const val NAME = "gmail_read_intent"
    private const val READ_ATTACHMENT = "gmail_read_attachment"
    private const val SAVE_ATTACHMENT = "gmail_save_attachment"
    internal val attachmentNames = setOf(READ_ATTACHMENT, SAVE_ATTACHMENT)
    private val attachmentProposals = attachmentNames.map { name ->
        ToolDefinition(name, (if (name == READ_ATTACHMENT) "Read the content of" else "Save to Downloads") +
            " one exact attachment from an observed Gmail message. Use its exact filename and message_id; " +
            "never use attachment IDs. Owner approval is required.",
            JSONObject("""{"type":"object","properties":{"message_id":{"type":"string"},""" +
                """"filename":{"type":"string"}},"required":["message_id","filename"],""" +
                """"additionalProperties":false}"""))
    }
    private val proposal = ToolDefinition(NAME,
        "Choose one personal Gmail read intent: list, search, open a listed message, or read its thread. " +
            "Use kind=history with a query (an address or topic) for the exchange with one correspondent, " +
            "kind=followup for recent unread mail needing attention, kind=awaiting for mail the owner sent " +
            "recently, to check for replies. " +
            "Use a listed position, last=true, or the exact observed message_id or thread_id. " +
            "Do not use for general Gmail instructions or for sending. Propose only this tool for a read intent.",
        JSONObject("""{"type":"object","properties":{"kind":{"type":"string","enum":["list","search","open",""" +
            """"thread","history","followup","awaiting"]},"query":{"type":"string","maxLength":300},"max_results":{"type":"integer",""" +
            """"minimum":1,"maximum":20},"position":{"type":"integer","minimum":1,"maximum":20},""" +
            """"last":{"type":"boolean"},"message_id":{"type":"string"},"thread_id":{"type":"string"}},""" +
            """"required":["kind"],"additionalProperties":false}"""))

    /** What one resolution needs to know about the turn. */
    private class Turn(
        val definitions: JSONArray,
        val context: List<Pair<String, String>>,
        val single: Boolean,
        val records: List<ToolExecutionRecord>,
    )

    fun definitions(tools: Collection<NativeTool>, eligible: Boolean, writesEligible: Boolean): JSONArray {
        val real = tools.map { it.definition }
        val names = real.map { it.name }.toSet()
        val out = real.toMutableList() // Retain the accepted direct read tools and their existing callers.
        if (eligible && names.containsAll(setOf(GmailTools.LIST, GmailTools.OPEN))) out += proposal
        if (writesEligible && names.containsAll(setOf(GmailTools.LIST, GmailTools.OPEN, ComposioExecutionTool.NAME)))
            out += GmailWriteIntent.definitions + attachmentProposals
        return JSONArray(out.map { tool ->
            JSONObject().put("type", "function").put("function", JSONObject()
                .put("name", tool.name).put("description", tool.description).put("parameters", tool.parameters))
        })
    }

    /** Called inside the ordinary core loop, after the original model call ID was checked. */
    fun resolve(call: NativeToolCall, definitions: JSONArray, context: List<Pair<String, String>>,
                single: Boolean, records: List<ToolExecutionRecord> = emptyList()): NativeToolCall? {
        val turn = Turn(definitions, context, single, records)
        return when {
            call.name == NAME -> readCall(call, turn)
            call.name in attachmentNames -> attachmentCall(call, turn)
            call.name in GmailWriteIntent.names -> writeCall(call, turn)
            call.name == ComposioExecutionTool.NAME -> directAttachment(call, turn)
            else -> call
        }
    }

    private fun readCall(call: NativeToolCall, turn: Turn): NativeToolCall? =
        if (turn.single && GmailIntentLookup.offered(turn.definitions, NAME))
            GmailReadMapping.map(call, turn.context)?.takeIf { GmailIntentLookup.offered(turn.definitions, it.name) }
        else null

    private fun withExecutor(call: NativeToolCall, turn: Turn): Boolean = turn.single &&
        GmailIntentLookup.offered(turn.definitions, call.name) &&
        GmailIntentLookup.offered(turn.definitions, ComposioExecutionTool.NAME)

    private fun attachmentCall(call: NativeToolCall, turn: Turn): NativeToolCall? {
        val args = (if (withExecutor(call, turn)) GmailIntentLookup.parse(call.arguments) else null)?.takeIf {
            it.length() == 2 && GmailIntentLookup.known("message_id", it.optString("message_id"), turn.context,
                turn.records)
        } ?: return null
        args.put("operation",
            if (call.name == READ_ATTACHMENT) GmailAttachmentRequest.READ else GmailAttachmentRequest.SAVE)
        return GmailAttachmentRequest.parse(args)?.let {
            NativeToolCall(call.id, ComposioExecutionTool.NAME,
                JSONObject().put("tool_slug", GmailAttachmentRequest.SLUG).put("arguments", args).toString())
        }
    }

    private fun writeCall(call: NativeToolCall, turn: Turn): NativeToolCall? =
        if (withExecutor(call, turn)) GmailWriteIntent.map(call)?.takeIf {
            call.name != GmailWriteIntent.REPLY || GmailIntentLookup.known("thread_id",
                GmailIntentLookup.parse(call.arguments)?.optString("thread_id"), turn.context, turn.records)
        } else null

    private fun directAttachment(call: NativeToolCall, turn: Turn): NativeToolCall? {
        val args = GmailIntentLookup.parse(call.arguments)?.optJSONObject("arguments") ?: return call
        val slug = GmailIntentLookup.parse(call.arguments)?.optString("tool_slug")
        return when {
            slug == GmailAttachmentRequest.SLUG -> GmailAttachmentRequest.parse(args)?.let { request ->
                call.takeIf { turn.single &&
                    GmailIntentLookup.known("message_id", request.messageId, turn.context, turn.records) }
            }
            // Every direct send or reply gets the same field validation as gmail_send / gmail_reply; a reply must
            // also name an observed thread, and one carrying a file is the only call of its turn.
            slug == GmailWriteIntent.REPLY_SLUG || slug == GmailWriteIntent.SEND_SLUG -> {
                val reply = slug == GmailWriteIntent.REPLY_SLUG
                val valid = GmailWriteIntent.map(NativeToolCall(call.id,
                    if (reply) GmailWriteIntent.REPLY else GmailWriteIntent.SEND, args.toString())) != null
                call.takeIf { valid && (!reply || GmailIntentLookup.known("thread_id", args.optString("thread_id"),
                    turn.context, turn.records)) && (!args.has("attachment_filename") || turn.single) }
            }
            else -> call
        }
    }

    suspend fun finishInsight(proposal: NativeToolCall, record: ToolExecutionRecord, ending: GmailEnding,
                              zone: java.time.ZoneId): AgentAnswer? = GmailInsight.finish(proposal, record, ending, zone)

    suspend fun finishAfter(proposal: NativeToolCall, record: ToolExecutionRecord, ending: GmailEnding): AgentAnswer? =
        when {
            GmailIntentFinish.isAttachmentEnding(proposal, record) -> GmailIntentFinish.finishAttachment(record, ending)
            GmailIntentFinish.isReadEnding(proposal, record) -> GmailIntentFinish.finishRead(record, ending)
            else -> GmailIntentFinish.finishWrite(proposal, record, ending)
        }
}
