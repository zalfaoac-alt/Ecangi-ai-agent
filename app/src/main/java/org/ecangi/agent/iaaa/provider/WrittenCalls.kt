package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject

/**
 * Open models sometimes write a call as text at the end of their reply instead of sending it as a call, and the service
 * passes the text on. It then stood in the answer as raw marks and the work was never done. Such a text becomes the
 * call it was meant to be, and goes through the same gates, limits and approvals as any other. Only what ends the reply
 * counts, and only a tool that was offered with this very request: an example inside an answer, or in a code block,
 * stays text.
 */
internal object WrittenCalls {
    private val END = Regex("""(?:<tool_call>\s*((?:(?!</?tool_call>)[\s\S])*?)\s*(?:</tool_call>|$)\s*)+$""")
    private val ONE = Regex("""<tool_call>\s*((?:(?!</?tool_call>)[\s\S])*?)\s*(?:</tool_call>|$)""")
    private val FUNCTION = Regex("""^<function=([\w.-]+)>([\s\S]*?)(?:</function>\s*)?$""")
    private val PARAMETER = Regex("""<parameter=([\w.-]+)>\s*([\s\S]*?)\s*</parameter>""")
    private const val FENCE = "```"

    fun read(turn: ModelTurn, tools: JSONArray): ModelTurn {
        val text = turn.content
        val end = if (turn.toolCalls.isNotEmpty() || text == null || "<tool_call>" !in text) null else END.find(text)
        // Inside a fence it is only shown, not called.
        val before = end?.let { turn.content.orEmpty().substring(0, it.range.first) }
        return if (before == null || before.split(FENCE).size % 2 == 0) turn else called(turn, before, end.value, tools)
    }

    private fun called(turn: ModelTurn, before: String, end: String, tools: JSONArray): ModelTurn {
        val offered = (0 until tools.length()).mapNotNull { tools.optJSONObject(it)?.optJSONObject("function") }
            .associate { it.optString("name") to it.optJSONObject("parameters")?.optJSONObject("properties") }
        val said = before.trim()
        // Nothing may be called now: the marks go, what was said stays.
        if (offered.isEmpty()) return turn.copy(content = said)
        val calls = ONE.findAll(end).map { call(it.groupValues[1], offered) }.toList()
        return if (calls.any { it == null }) turn else turn.copy(content = said.ifEmpty { null }, toolCalls =
            calls.filterNotNull())
    }

    private fun call(body: String, offered: Map<String, JSONObject?>): NativeToolCall? {
        val marked = FUNCTION.find(body)
        val (name, arguments) = if (marked != null) marked.groupValues[1] to marked(
            marked.groupValues[2], offered[marked.groupValues[1]])
            else runCatching { JSONObject(body) }.getOrNull().let {
                o -> o?.optString("name").orEmpty() to o?.optJSONObject("arguments") }
        return if (name in offered && arguments != null) NativeToolCall("", name, arguments.toString()) else null
    }

    /** Everything between the marks is text; what the tool wants as a number, a yes or no or a list is read as such. */
    private fun marked(body: String, properties: JSONObject?) = JSONObject().apply {
        PARAMETER.findAll(body).forEach { one ->
            val (name, value) = one.destructured
            val kind = properties?.optJSONObject(name)?.opt("type") as? String
            put(name, if (kind == null || kind == "string") value else runCatching { JSONArray("[$value]").get(0) }
                .getOrDefault(value))
        }
    }
}
