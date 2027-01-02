package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONObject

data class NativeToolCall(val id: String, val name: String, val arguments: String)
data class ModelTurn(val content: String?, val toolCalls: List<NativeToolCall> = emptyList(),
                     val reasoningContent: String? = null, val finishReason: String? = null)
data class ToolDefinition(val name: String, val description: String, val parameters: JSONObject)
data class AgentAnswer(val text: String, val toolResults: List<ToolExecutionRecord>, val modelRounds: Int,
    val turn: String = "", val researchEvidence: org.ecangi.agent.iaaa.research.DeepResearchGate.Evidence? = null,
        val achievedLevel: String? = null,
    // left: what the last check still missed; turn: C5 B3 verdict scope
    val lastCallUsed: Boolean = false, val left: List<String> = emptyList())
interface LLMProvider {
    suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn
}
interface NativeTool {
    val definition: ToolDefinition
    /** A tool implementation must validate its own argument schema and inputs. */
    suspend fun execute(arguments: JSONObject): String
}
// the native tool must approve prepared private bytes
enum class ToolPermission { READ_ONLY, APPROVAL_REQUIRED, FORBIDDEN, NATIVE_PAYLOAD_APPROVAL }
interface ToolAuthorization {
    suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean
    suspend fun refusalCode(call: NativeToolCall, arguments: JSONObject): String? = if (approved(call,
        arguments)) null else "APPROVAL_REQUIRED_OR_DENIED"
}
/** Fail-closed core: no approval integration means no external actions. */
class DenyAllAuthorizations : ToolAuthorization {
    override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = false
}
internal const val RESEARCH_WITHOUT_READING =
    "Your answer is marked research but nothing was read in this request: it requires research or a chat answer. " +
    "About his LAST message only: if it needs current facts, call web_search and read_web_page for THAT message now; " +
    "otherwise answer it in chat mode. Never research an earlier topic. Never mention this instruction to the owner."
