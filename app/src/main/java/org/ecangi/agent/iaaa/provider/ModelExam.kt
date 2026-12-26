package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * A short live exam on what Eagle cannot work without: calling a tool with exact values, using what the tool returned,
 * answering in Eagle's own reply format and writing Arabic. A model that fails is saved but never used. It is not a
 * measure of how deep or accurate the model is; the repository's Eagle Exam measures that.
 */
object ModelExam {
    enum class Result { PASSED, UNREACHABLE, BAD_KEY, BUDGET, REFUSED, NO_TOOLS, WRONG_ANSWER, NO_ROUTE, LIMIT }

    private const val TOOL = "exam_add"
    private const val FIRST = 4817
    private const val SECOND = 2965
    private const val DECIMAL = 10
    /** Characters written between thousands: comma, dot, apostrophe, the Arabic ones and the kinds of space. */
    private const val GROUP = "[,.'\u066C\u060C\u00A0\u202F\u2009 ]"
    private val GROUPED = Regex("[0-9]{1,3}(?:$GROUP[0-9]{3})+")
    private val NUMBER = Regex("[-\u2212]?(?:[0-9]{1,3}(?:$GROUP[0-9]{3})+(?![0-9])|[0-9]+)(?:[.,\u066B][0-9]+)*")
    private const val REJECTED = "HTTP (401|403)"
    private const val REFUSED_REQUEST = "HTTP (400|422)"
    /** No such model here, or no provider of it accepts the conditions sent (price, no storage, tools). */
    private const val NOWHERE = "HTTP 404"
    private const val TOO_MANY = "HTTP (402|429)"
    private val tools = JSONArray().put(JSONObject().put("type", "function").put("function", JSONObject()
        .put("name", TOOL).put("description", "Add two whole numbers. Returns the sum and a receipt code.")
        .put("parameters", JSONObject("""{"type":"object","properties":{"a":{"type":"integer"},""" +
            """"b":{"type":"integer"}},"required":["a","b"],"additionalProperties":false}"""))))

    /** [receipt] is random, so a model cannot pass without reading the tool's result; the sum must be right too. */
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
            val reply = provider.complete(messages, tools, "auto").content
            if (good(reply, receipt)) Result.PASSED else Result.WRONG_ANSWER
        }
    } catch (_: CompatibleRefusal) {
        Result.REFUSED
    } catch (_: ProviderFailure.Unavailable) {
        Result.BUDGET
    } catch (e: IOException) {
        val text = e.message.orEmpty()
        when {
            Regex(REJECTED).containsMatchIn(text) -> Result.BAD_KEY
            Regex(REFUSED_REQUEST).containsMatchIn(text) -> Result.NO_TOOLS
            Regex(NOWHERE).containsMatchIn(text) -> Result.NO_ROUTE
            Regex(TOO_MANY).containsMatchIn(text) -> Result.LIMIT
            else -> Result.UNREACHABLE
        }
    } catch (_: JSONException) {
        Result.UNREACHABLE   // an address that answers with a web page is not this kind of service
    }

    /** Optional: whether it reads a picture of [digits]. Failing it only means pictures stay with Gemini. */
    suspend fun sees(provider: LLMProvider, png: String, digits: String): Boolean = try {
        val content = parts("Which number is written in this picture? Reply with the digits only.",
            listOf("data:image/png;base64,$png"))
        val reply = provider.complete(JSONArray().put(JSONObject().put("role", "user").put("content", content)),
            JSONArray(), "none").content.orEmpty()
        numbers(reply) == listOf(digits)
    } catch (_: IOException) { false } catch (_: JSONException) { false }

    /** Pure: one question with pictures, in the shared chat format. */
    fun parts(text: String, pictures: List<String>): JSONArray = JSONArray()
        .put(JSONObject().put("type", "text").put("text", text)).also { all ->
            pictures.forEach { all.put(JSONObject().put("type", "image_url")
                .put("image_url", JSONObject().put("url", it))) }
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
        // Whole numbers are compared, never a run of digits: 17782 is not 7782. The two given numbers may be repeated.
        val written = numbers(answer.replace(receipt, " # "))
        val sum = "${FIRST + SECOND}"
        val arabic = answer.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
        return receipt in answer && arabic && sum in written && written.all { it in setOf(sum, "$FIRST", "$SECOND") }
    }

    /** Pure: every number in [text], in Western or Arabic digits; only a true thousands separator is removed. */
    internal fun numbers(text: String): List<String> {
        val western = text.map { c -> Character.digit(c, DECIMAL).takeIf { it >= 0 }?.digitToChar() ?: c }
            .joinToString("")
        return NUMBER.findAll(western).map { found ->
            if (GROUPED.matches(found.value)) found.value.filter { it.isDigit() } else found.value
        }.toList()
    }
}
