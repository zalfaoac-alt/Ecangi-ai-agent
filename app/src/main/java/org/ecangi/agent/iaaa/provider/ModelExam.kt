package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import org.json.JSONObject

/**
 * A short live exam on what Eagle cannot work without: calling a tool with exact values, using what the tool returned,
 * answering in Eagle's own reply format and writing Arabic. A model that fails is saved but never used. It is not a
 * measure of how deep or accurate the model is; the repository's Eagle Exam measures that.
 */
object ModelExam {
    enum class Result { PASSED, UNREACHABLE, BAD_KEY, BUDGET, NO_TOOLS, WRONG_ANSWER }

    private const val TOOL = "exam_add"
    private const val FIRST = 4817
    private const val SECOND = 2965
    private const val REJECTED = "HTTP (401|403)"
    private const val REFUSED_REQUEST = "HTTP (400|404|422)"
    private val tools = JSONArray().put(JSONObject().put("type", "function").put("function", JSONObject()
        .put("name", TOOL).put("description", "Add two whole numbers. Returns the sum and a receipt code.")
        .put("parameters", JSONObject("""{"type":"object","properties":{"a":{"type":"integer"},""" +
            """"b":{"type":"integer"}},"required":["a","b"],"additionalProperties":false}"""))))

    /** [receipt] is random, so a model cannot pass without reading the tool's result. */
    suspend fun run(provider: LLMProvider, receipt: String): Result = try {
        val messages = JSONArray().put(message("system", "You are a personal agent. Use the offered tool when asked. " +
            "Your final reply is only one JSON object: {\"answer\":\"...\"}."))
            .put(message("user", "Call $TOOL with a=$FIRST and b=$SECOND. Then tell me in Arabic what the sum is, " +
                "and copy the receipt code exactly."))
        val asked = provider.complete(messages, tools, "auto")
        val call = asked.toolCalls.singleOrNull()?.takeIf(::exact)
        if (call == null) Result.NO_TOOLS else {
            messages.put(assistant(asked, call)).put(message("tool", JSONObject().put("sum", FIRST + SECOND)
                .put("receipt", receipt).toString()).put("tool_call_id", call.id))
            if (good(provider.complete(messages, tools, "auto").content, receipt)) Result.PASSED else Result.WRONG_ANSWER
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: ProviderFailure.Unavailable) {
        Result.BUDGET
    } catch (e: Exception) {
        val text = e.message.orEmpty()
        when {
            Regex(REJECTED).containsMatchIn(text) -> Result.BAD_KEY
            Regex(REFUSED_REQUEST).containsMatchIn(text) -> Result.NO_TOOLS
            else -> Result.UNREACHABLE
        }
    }

    private fun message(role: String, content: String) = JSONObject().put("role", role).put("content", content)

    private fun assistant(turn: ModelTurn, call: NativeToolCall) = JSONObject().put("role", "assistant")
        .put("content", turn.content ?: JSONObject.NULL).put("tool_calls", JSONArray().put(JSONObject()
            .put("id", call.id).put("type", "function").put("function", JSONObject().put("name", call.name)
                .put("arguments", call.arguments))))

    private fun exact(call: NativeToolCall): Boolean = call.name == TOOL && runCatching {
        JSONObject(call.arguments).let { it.getInt("a") == FIRST && it.getInt("b") == SECOND }
    }.getOrDefault(false)

    private fun good(content: String?, receipt: String): Boolean {
        val bare = content.orEmpty().trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val answer = runCatching { JSONObject(bare).getString("answer") }.getOrDefault("")
        return receipt in answer && answer.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
    }
}
