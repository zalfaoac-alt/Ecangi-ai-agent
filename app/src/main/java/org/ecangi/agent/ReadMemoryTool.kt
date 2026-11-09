package org.ecangi.agent

import android.content.Context
import org.json.JSONObject

/** Reads an explicitly named fact from Room; never uses conversation history. */
class ReadMemoryTool(context: Context) : LocalAgentTool {
    override val name = "read_memory"
    override val description = "Read a stored fact by key from Room"
    private val dao = SovereignDatabase.get(context).dao()
    override suspend fun run(input: String): String {
        val key = JSONObject(input).getString("key").trim()
        require(key.length in 1..100)
        val record = dao.memory("fact:" + key)
        return JSONObject()
            .put("found", record != null)
            .put("key", key)
            .put("value", if (record == null) JSONObject.NULL else record.content.removePrefix("$key: "))
            .put("source", "room")
            .toString()
    }
}
