package org.ecangi.agent.cleanv2

import android.content.Context
import java.io.File
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cite.CapabilityManifest
import org.ecangi.agent.iaaa.cite.ChatAnswerAssembler
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.tools.*
import org.json.JSONArray
import org.json.JSONObject

/** One chat turn: tools, capability-aware system prompt, the model run, and how the reply is shown. */
object ChatTurn {
    /** Stored for old-format checked answers; VerificationCodec cannot read it, so labels never vanish. */
    const val LEGACY_VERIFICATION = "legacy-lines"

    data class Reply(
        val message: ChatMessage,
        val lines: List<AnswerSourceFlow.Line>?,
        val cited: CitedAnswerVerifier.Result?
    )

    fun systemMessages(tools: List<Pair<String, String>>, modules: List<String>,
                       today: String, zone: String): JSONArray =
        JSONArray().put(JSONObject().put("role", "system")
            .put("content", ChatPrompts.system(CapabilityManifest.build(tools, modules), today, zone)))

    /** Tool list and permissions are unchanged from the previous CleanChatScreen code. */
    suspend fun run(context: Context, memory: SovereignMemory, approvals: ToolAuthorization,
                    prompt: String, previous: List<ChatMessage>): AgentAnswer {
        val arithmetic = ArithmeticNativeTool()
        val web = WebSearchNativeTool()
        val read = ReadFileNativeTool(context)
        val save = SaveToFileNativeTool(context)
        val remember = RememberNativeTool(memory)
        val recall = RecallNativeTool(memory)
        val forget = ForgetNativeTool(memory)
        val readDoc = ReadDocumentNativeTool(File(context.filesDir, "documents").also { it.mkdirs() })
        val clock = ClockNativeTool()
        val readWeb = ModelProviderFactory.createReadWebTool(SourceLedger(context.filesDir))
        val tools = listOf(arithmetic, web, readWeb, read, save, remember, recall, forget, readDoc, clock)
        val registry = ModuleRegistry.forApp(context)
        val system = systemMessages(
            (tools + registry.enabledTools().map { it.tool }).map { it.definition.name to it.definition.description },
            registry.rows.value.filter { it.enabled }.map { it.name },
            java.time.LocalDate.now().toString(), java.time.ZoneId.systemDefault().id)
        return NativeToolOrchestrator(
            ModelProviderFactory.create(context),
            tools,
            mapOf(
                arithmetic.definition.name to ToolPermission.READ_ONLY,
                web.definition.name to ToolPermission.READ_ONLY,
                read.definition.name to ToolPermission.READ_ONLY,
                save.definition.name to ToolPermission.APPROVAL_REQUIRED,
                // Writes lasting memory: asks the owner unless his own question asked to remember (RunPolicy).
                remember.definition.name to ToolPermission.APPROVAL_REQUIRED,
                recall.definition.name to ToolPermission.READ_ONLY,
                forget.definition.name to ToolPermission.APPROVAL_REQUIRED,
                readDoc.definition.name to ToolPermission.READ_ONLY,
                clock.definition.name to ToolPermission.READ_ONLY,
                readWeb.definition.name to ToolPermission.READ_ONLY
            ),
            approvals
        ).run(prompt, previous.map { it.role to it.content }, systemMessages = system, envelopeMode = true)
    }

    /** Legacy JSON arrays keep the existing AnswerSourceFlow path; raw JSON is never shown. */
    fun reply(response: AgentAnswer, sourceFlow: AnswerSourceFlow, failedText: (String) -> String,
              ensureRunning: () -> Unit = {}): Reply {
        val sources = sourceFlow.sessionSources(response.toolResults)
        val toolsUsed = response.toolResults.any {
            it.success && (it.name == "read_web_page" || it.name == "web_search")
        }
        val computed = response.toolResults.filter { it.name == "arithmetic" && it.success }
            .mapNotNull { runCatching { JSONObject(it.output).get("result").toString() }.getOrNull() }
            .toSet()
        val checker = SourceSupportChecker()
        val quoteCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String): String? {
                val r = checker.checkLiteralQuote(sourceId, quote, sources)
                return if (r.status == "SUPPORTED") null else (r.reason ?: "no_matching_quote")
            }
            // Only pages read in this request are searched; the quote must still be verbatim.
            override fun sourceFor(quote: String): String? =
                sources.keys.firstOrNull { reasonOrNull(it, quote) == null }
        }
        val outcome = if (response.text == AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER)
            ChatAnswerAssembler.Outcome.Legacy(response.text)
        else ChatAnswerAssembler.assemble(response.text, toolsUsed, quoteCheck, computed)
        return when (outcome) {
            is ChatAnswerAssembler.Outcome.Legacy -> {
                val examined = sourceFlow.verifyClaims(outcome.raw, sources, ensureRunning)
                // Legacy lines live only in screen memory; the marker makes a rebuilt screen show
                // "verification details unavailable" instead of a clean-looking answer.
                Reply(ChatMessage("assistant", examined.displayText,
                    verification = if (examined.lines != null) LEGACY_VERIFICATION else null), examined.lines, null)
            }
            is ChatAnswerAssembler.Outcome.Verified ->
                Reply(ChatMessage("assistant", outcome.result.plainText,
                    verification = VerificationCodec.encode(outcome.result)), null, outcome.result)
            is ChatAnswerAssembler.Outcome.Failed ->
                Reply(ChatMessage("assistant", failedText(outcome.code)), null, null)
        }
    }
}
