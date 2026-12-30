package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** An authorized native memory receipt can taint later model-generated messages, not just its own content.
 * Keep the local execution evidence intact; project only what may leave the turn after revocation. */
internal class MemoryReplayFence(private val permit: MemorySwitch.Permit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MemoryReplayFence>
    private var firstReceipt: String? = null
    private var lastProjection: String? = null
    private val safeClock = mutableMapOf<String, String>()

    @Synchronized fun observe(record: ToolExecutionRecord) {
        if (record.success && !MemorySwitch.permits(true, record.name) && firstReceipt == null)
            firstReceipt = record.id
        // Clock's built-in native implementation reads only device time; no arguments or memory input.
        if (firstReceipt != null && record.success && record.name == "get_time") safeClock[record.id] = record.output
    }

    @Synchronized fun project(messages: JSONArray): JSONArray =
        if (permit.holds() || firstReceipt == null || messages.toString() == lastProjection) messages
        else revoked(messages, requireNotNull(firstReceipt)).also { lastProjection = it.toString() }

    private fun revoked(messages: JSONArray, anchor: String): JSONArray {
        val rows = (0 until messages.length()).map { messages.getJSONObject(it) }
        val start = rows.indexOfFirst { it.optString("role") == "tool" && it.optString("tool_call_id") == anchor }
        if (start < 0) throw ProviderFailure.Unavailable(MemorySwitch.REVOKED)
        val previousIds = rows.take(start).flatMap { row ->
            val calls = row.optJSONArray("tool_calls") ?: JSONArray()
            (0 until calls.length()).map { calls.getJSONObject(it).getString("id") }
        }.toSet()
        val aliases = mutableMapOf<String, String>()
        val projected = JSONArray()
        rows.take(start).forEach { projected.put(it) }
        rows.drop(start).forEach { row ->
            val role = row.optString("role")
            val safe = when (role) {
                "tool" -> tool(row, previousIds, aliases)
                "assistant" -> assistant(row, aliases)
                else -> JSONObject().put("role", if (role == "user") "user" else "system")
                    .put("content", "Memory authority was revoked for this turn. Continue without prior memory results.")
            }
            projected.put(safe)
        }
        return projected
    }

    private fun tool(row: JSONObject, previousIds: Set<String>, aliases: Map<String, String>): JSONObject {
        val id = row.getString("tool_call_id")
        val alias = if (id in previousIds) id else aliases[id]
            ?: throw ProviderFailure.Unavailable(MemorySwitch.REVOKED)
        val safe = safeClock[id]?.let { JSONObject().put("success", true).put("output", it) }
            ?: JSONObject().put("output", "Prior result withheld after memory revocation. Do not repeat the operation.")
        return JSONObject().put("role", "tool").put("tool_call_id", alias).put("content", safe.toString())
    }

    private fun assistant(row: JSONObject, aliases: MutableMap<String, String>): JSONObject {
        val calls = row.optJSONArray("tool_calls") ?: JSONArray()
        val safeCalls = JSONArray()
        for (i in 0 until calls.length()) {
            val id = calls.getJSONObject(i).getString("id")
            val alias = aliases.getOrPut(id) { "revoked-tool-${aliases.size + 1}" }
            safeCalls.put(JSONObject().put("id", alias).put("type", "function").put("function",
                JSONObject().put("name", if (id in safeClock) "get_time" else "withheld_tool")
                    .put("arguments", "{}")))
        }
        return JSONObject().put("role", "assistant")
            .put("content", if (calls.length() > 0) JSONObject.NULL else MemorySwitch.REVOKED)
            .apply { if (calls.length() > 0) put("tool_calls", safeCalls) }
    }
}
