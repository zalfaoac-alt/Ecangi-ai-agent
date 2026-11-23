package org.ecangi.agent.e2e

import kotlinx.coroutines.awaitCancellation
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject

/** Instrumentation-only scripted model. Never calls a remote API. */
class FakeModelProvider(private val mode: Mode) : LLMProvider {
    enum class Mode { FACT, MIXED, ANALYSIS, INVALID, TRUNCATED, WAIT_FOR_STOP }

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        when (mode) {
            Mode.WAIT_FOR_STOP -> awaitCancellation()
            Mode.TRUNCATED -> return ModelTurn("[{\"type\":\"fact\",", finishReason = "length")
            Mode.INVALID -> return ModelTurn("[{broken-json]", finishReason = "stop")
            else -> Unit
        }
        val toolResults = (0 until messages.length()).mapNotNull { i ->
            messages.optJSONObject(i)?.takeIf { it.optString("role") == "tool" }
                ?.optString("content")?.takeIf { it.isNotBlank() }
                ?.let { JSONObject(JSONObject(it).getString("output")) }
        }
        if (toolResults.isEmpty()) {
            val urls = if (mode == Mode.ANALYSIS) listOf(FakeReadWebTool.URL_A, FakeReadWebTool.URL_B)
                else listOf(FakeReadWebTool.URL_A)
            return ModelTurn(null, toolCalls = urls.mapIndexed { i, url ->
                NativeToolCall("fixture-$i", "read_web_page", JSONObject().put("url", url).toString())
            }, finishReason = "tool_calls")
        }
        val facts = toolResults.map { source -> JSONObject()
            .put("type", "fact")
            .put("text", source.getString("text"))
            .put("quote", source.getString("text"))
            .put("sourceId", source.getString("sourceId"))
        }
        val answer = JSONArray().also { arr -> facts.forEach { arr.put(it) } }
        if (mode == Mode.MIXED) answer.put(JSONObject()
            .put("type", "fact")
            .put("text", "Ignacio fixture paraphrase that is not the quote.")
            .put("quote", toolResults.first().getString("text"))
            .put("sourceId", toolResults.first().getString("sourceId")))
        if (mode == Mode.ANALYSIS) answer.put(JSONObject()
            .put("type", "analysis")
            .put("text", "بينما سجل المصدر الأول 500 وحدة، سجل المصدر الثاني 450 وحدة.")
            .put("basis", JSONArray().put(0).put(1)))
        return ModelTurn(answer.toString(), finishReason = "stop")
    }
}
