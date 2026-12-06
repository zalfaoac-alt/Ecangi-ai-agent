package org.ecangi.agent.iaaa.tools

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

/**
 * Three memory tools implementing NativeTool (the interface from IAAACore.kt).
 * remember writes and forget moves entries to the trash; forget gates its resolved snapshot at dispatch,
 * and ChatTurn requires approval for remember unless the owner explicitly asked for it. None of them touches user files or the network.
 */

class RememberNativeTool(private val memory: SovereignMemory) : NativeTool {
    override val definition = ToolDefinition(
        name = "remember",
        description = "Save a fact to the agent's persistent memory.",
        parameters = JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("key", JSONObject().put("type", "string").put("description", "Short label"))
                put("value", JSONObject().put("type", "string").put("description", "Content to remember"))
            })
            put("required", JSONArray().put("key").put("value"))
        }
    )

    override suspend fun execute(arguments: JSONObject): String {
        val key = arguments.optString("key", "").trim()
        if (key.isBlank()) return errorJson("missing key")
        if (kotlin.coroutines.coroutineContext[org.ecangi.agent.cleanv2.TemporaryChat.Key] != null)
            return errorJson("temporary chat: nothing is saved to memory; tell the owner to ask again in a normal chat")
        val value = arguments.optString("value", "")
        val entry = memory.remember(key, value)
        return JSONObject().apply {
            put("status", "saved")
            put("id", entry.id)
            put("key", entry.key)
        }.toString()
    }

    private fun errorJson(reason: String) =
        JSONObject().put("status", "error").put("reason", reason).toString()
}

class RecallNativeTool(private val memory: SovereignMemory) : NativeTool {
    override val definition = ToolDefinition(
        name = "recall",
        description = "Retrieve entries from memory by key, or all entries if key is empty.",
        parameters = JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("key", JSONObject().put("type", "string").put("description", "Optional label to filter by"))
            })
        }
    )

    override suspend fun execute(arguments: JSONObject): String {
        val key = arguments.optString("key", "").trim()
        val entries = if (key.isBlank()) memory.recallAll() else memory.recall(key)
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id); put("key", e.key)
                put("value", e.value); put("timestamp", e.timestamp)
            })
        }
        return JSONObject().apply {
            put("status", "ok")
            put("count", entries.size)
            put("entries", arr)
        }.toString()
    }
}
