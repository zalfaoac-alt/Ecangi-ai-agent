package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONException
import org.json.JSONObject

/** Runs only after a real, successful native thinking call with boolean research=true. */
internal object DeepResearchEntry {
    suspend fun onCall(record: ToolExecutionRecord, call: NativeToolCall, provider: LLMProvider,
                       tools: Map<String, NativeTool>, question: String, budget: Int,
                       lessons: String = "", handoff: (suspend (String, String) -> AgentAnswer?)? = null,
                       dispatch: suspend (NativeToolCall) -> ToolExecutionRecord): AgentAnswer? {
        if (call.name != DeepThinking.NAME || !record.success || call.id != record.id) return null
        val request = try { JSONObject(call.arguments) } catch (_: JSONException) { return null }
        if (request.opt("research") != true || DeepResearchGate.receipt(record)?.opt("mode") != "deep") return null
        val search = tools["web_search"] ?: return unavailable()
        val read = tools["read_web_page"] ?: return unavailable()
        val subject = researchSubject(request)
        val persistable = kotlin.coroutines.coroutineContext[org.ecangi.agent.cleanv2.TemporaryChat.Key] == null &&
            !org.ecangi.agent.iaaa.governance.StrictLocal.on()
        if (persistable && !org.ecangi.agent.iaaa.deepmemory.SecretFilter.isSecret(question))
            handoff?.invoke(question, subject)?.let { return it }
        return DeepResearchEngine(provider, search, read, dispatch = dispatch, maxToolCalls = budget,
            arithmetic = tools["arithmetic"] ?: ArithmeticNativeTool(),
            library = { asked -> EarlierResearch.of(tools[org.ecangi.agent.iaaa.library.ResearchLibraryTool.NAME],
                asked) }).runAccepted(researchRequest(question, subject), lessons)
    }

    private fun unavailable() = AgentAnswer(
        """{"mode":"chat","answer":"","citations":[]}""", emptyList(), 0,
        researchEvidence = DeepResearchGate.Evidence(0, false))
}
