package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Pure rules for one request and one reply, whichever service it goes to. */
internal object ProviderTurn {
    private const val ASCII = 128
    private const val PLAIN_PER_TOKEN = 3

    /** The size of a request in tokens, rather too high than too low: other scripts take more than Latin letters. */
    fun tokens(body: JSONObject): Int = body.toString().let { text ->
        val plain = text.count { it.code < ASCII }
        plain / PLAIN_PER_TOKEN + text.length - plain + 1
    }

    /** Some services send no id for a call or the same one again; within one task every call needs its own. */
    fun distinct(turn: ModelTurn, messages: JSONArray): ModelTurn {
        val used = (0 until messages.length()).flatMapTo(hashSetOf()) { ids(messages.optJSONObject(it)) }
        return turn.copy(toolCalls = turn.toolCalls.map { call ->
            if (used.add(call.id)) call else call.copy(id = "call_" + UUID.randomUUID()).also { used += it.id }
        })
    }

    private fun ids(message: JSONObject?): List<String> {
        val calls = message?.optJSONArray("tool_calls") ?: return emptyList()
        return (0 until calls.length()).map { calls.getJSONObject(it).optString("id") }
    }
}
