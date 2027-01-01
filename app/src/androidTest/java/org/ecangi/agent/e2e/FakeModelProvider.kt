package org.ecangi.agent.e2e

import kotlinx.coroutines.awaitCancellation
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject

/** Instrumentation-only scripted model. Never calls a remote API. */
class FakeModelProvider(private val mode: Mode) : LLMProvider {
    enum class Mode { FACT, MIXED, ANALYSIS, INVALID, TRUNCATED, WAIT_FOR_STOP, ENVELOPE_CHAT, ENVELOPE_RESEARCH, PLAIN_PROSE, ENVELOPE_RICH }

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        // C5 Batch 2: the semantic assessment of a real turn (SemanticJudge); this fake model agrees that each cited
        // sentence is stated by its quotes and that uncited prose is analysis, as a model that agrees would.
        val last = messages.optJSONObject(messages.length() - 1)?.optString("content").orEmpty()
        if (last.startsWith("For each numbered item")) return ModelTurn(JSONObject().put("items", JSONArray(
            Regex("\\[(\\d+)] SENTENCE: .*\\n\\s+(WITHOUT evidence|EVIDENCE)").findAll(last).map {
                JSONObject().put("i", it.groupValues[1].toInt()).put("verdict", if (it.groupValues[2] == "EVIDENCE") "supported" else "analysis")
            }.toList())).toString(), finishReason = "stop")
        when (mode) {
            Mode.ENVELOPE_CHAT -> return ModelTurn(JSONObject().put("mode", "chat")
                .put("answer", "Hello! I can search the web, read pages and verify quotes for you.")
                .put("citations", JSONArray()).toString(), finishReason = "stop")
            Mode.PLAIN_PROSE -> return ModelTurn("Hello there, how can I help you today?", finishReason = "stop")
            Mode.WAIT_FOR_STOP -> awaitCancellation()
            Mode.TRUNCATED -> return ModelTurn("[{\"type\":\"fact\",", finishReason = "length")
            Mode.INVALID -> return ModelTurn(BROKEN, finishReason = "stop")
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
        if (mode == Mode.ENVELOPE_RESEARCH || mode == Mode.ENVELOPE_RICH) {
            val source = toolResults.first()
            return ModelTurn(JSONObject().put("mode", "research")
                .put("answer", if (mode == Mode.ENVELOPE_RICH) RICH_ANSWER else
                    "According to the first report, its verified sample has 500 units [1]. " +
                    "A later page claims 900 units [1].")
                // The rich answer omits sourceId, as DeepSeek did on the phone: the app must find the page
                // from the verbatim quote among pages read in this request.
                .put("citations", JSONArray().put(JSONObject().put("n", 1)
                    .apply { if (mode != Mode.ENVELOPE_RICH) put("sourceId", source.getString("sourceId")) }
                    .put("quote", source.getString("text"))))
                .toString(), finishReason = "stop")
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

    companion object {
        /** The app's own form, cut in the middle: never free text, so never shown. */
        const val BROKEN = "{\"mode\":\"chat\",\"answer\":broken-form"
        /** Bold, a GFM table with an in-cell citation, an uncited cell and a summary of a cited figure. */
        const val RICH_ANSWER = "**Summary**: the first report counts 500 units [1].\n\n" +
            "| Report | Units |\n|---|---|\n| First | 500 [1] |\n| Later page | 900 |\n\n" +
            "Overall the first report lists 500 units."
    }
}

/**
 * The separate question about his own limits (LimitsReading) comes once, beside the steps a scripted mind counts. These
 * scripted requests hold no limit, and that is the answer; null for every other question.
 */
internal fun noLimits(messages: org.json.JSONArray): org.ecangi.agent.iaaa.ModelTurn? =
    org.ecangi.agent.iaaa.ModelTurn("""{"facts":[],"done":[]}""").takeIf {
        "statements that nobody can check" in messages.optJSONObject(0)?.optString("content").orEmpty() } ?:
    org.ecangi.agent.iaaa.ModelTurn("""{"limits":[]}""").takeIf {
        "limits HOW the assistant may work" in messages.optJSONObject(0)?.optString("content").orEmpty() }
