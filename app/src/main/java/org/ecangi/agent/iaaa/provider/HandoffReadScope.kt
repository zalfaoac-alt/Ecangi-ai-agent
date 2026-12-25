package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Executor-issued, in-process capability for one exact model boundary. A remote model cannot
 * mint it from a tool result. It permits only known idempotent reads, never an external action.
 * [readOnly]: every call so far only read, so there is nothing a new service could repeat.
 */
internal class HandoffReadScope(
    private val history: String, private val readNames: Set<String>, private val settledIds: Set<String>,
    private val readOnly: Boolean = false
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<HandoffReadScope>

    private data class Prior(val ids: Set<String>, val calls: Set<String>)
    private fun prior(messages: JSONArray): Prior? = runCatching {
        if (messages.toString() != history) return null
        val ids = linkedSetOf<String>()
        val results = linkedSetOf<String>()
        val calls = linkedSetOf<String>()
        for (i in 0 until messages.length()) {
            val row = messages.getJSONObject(i)
            val proposed = row.optJSONArray("tool_calls")
            if (proposed != null) {
                for (j in 0 until proposed.length()) {
                    val tool = proposed.getJSONObject(j)
                    val id = tool.getString("id")
                    val function = tool.getJSONObject("function")
                    require(id.isNotBlank() && ids.add(id))
                    calls += signature(function.getString("name"), function.getString("arguments"))
                }
            }
            if (row.optString("role") == "tool") {
                val id = row.getString("tool_call_id")
                require(id in ids && results.add(id))
            }
        }
        require(ids == results && ids == settledIds)
        Prior(ids, calls)
    }.getOrNull()

    fun changedNothing(messages: JSONArray): Boolean = readOnly && valid(messages)

    fun valid(messages: JSONArray): Boolean = prior(messages) != null

    fun tools(messages: JSONArray, definitions: JSONArray): JSONArray {
        if (!valid(messages)) return JSONArray()
        return JSONArray().apply {
            for (i in 0 until definitions.length()) {
                val item = definitions.optJSONObject(i) ?: continue
                if (item.optJSONObject("function")?.optString("name") in readNames) put(item)
            }
        }
    }

    fun accepts(messages: JSONArray, offered: JSONArray, calls: List<NativeToolCall>): Boolean {
        if (calls.isEmpty()) return true
        return prior(messages)?.let { settled -> acceptsSettled(settled, offered, calls) } ?: false
    }

    private fun acceptsSettled(prior: Prior, offered: JSONArray, calls: List<NativeToolCall>): Boolean {
        val allowed = (0 until offered.length()).mapNotNull {
            offered.optJSONObject(it)?.optJSONObject("function")?.optString("name")
        }.toSet()
        val ids = prior.ids.toMutableSet()
        val signatures = prior.calls.toMutableSet()
        return runCatching {
            calls.all { call -> call.name in allowed && call.name in readNames &&
                call.id.isNotBlank() && ids.add(call.id) && signatures.add(signature(call.name, call.arguments)) }
        }.getOrDefault(false)
    }

    private fun signature(name: String, args: String): String {
        val parser = JSONTokener(args)
        val value = parser.nextValue() as? JSONObject ?: error("Invalid tool arguments")
        require(parser.nextClean() == '\u0000')
        return name + ":" + canonical(value)
    }
    private fun canonical(value: Any?): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") {
            JSONObject.quote(it) + ":" + canonical(value.get(it))
        }
        is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
        is String -> JSONObject.quote(value)
        is Number -> java.math.BigDecimal(value.toString()).stripTrailingZeros().toString()
        is Boolean -> value.toString()
        else -> "null"
    }
}
