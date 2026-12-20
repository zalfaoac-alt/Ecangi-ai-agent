package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONException
import org.json.JSONObject

/** Runs only after a real, successful native thinking call with boolean research=true. */
internal object DeepResearchEntry {
    suspend fun onCall(record: ToolExecutionRecord, call: NativeToolCall, provider: LLMProvider,
                       tools: Map<String, NativeTool>, question: String, budget: Int,
                       lessons: String = "", dispatch: suspend (NativeToolCall) -> ToolExecutionRecord): AgentAnswer? {
        if (call.name != DeepThinking.NAME || !record.success || call.id != record.id) return null
        val request = try { JSONObject(call.arguments) } catch (_: JSONException) { return null }
        if (request.opt("research") != true || DeepResearchGate.receipt(record)?.opt("mode") != "deep") return null
        val search = tools["web_search"] ?: return unavailable()
        val read = tools["read_web_page"] ?: return unavailable()
        return DeepResearchEngine(provider, search, read, dispatch = dispatch, maxToolCalls = budget,
            arithmetic = tools["arithmetic"] ?: ArithmeticNativeTool()).runAccepted(question, lessons)
    }

    private fun unavailable() = AgentAnswer(
        """{"mode":"chat","answer":"","citations":[]}""", emptyList(), 0,
        researchEvidence = DeepResearchGate.Evidence(0, false))
}
