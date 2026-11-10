package org.ecangi.agent

import android.content.Context
import org.json.JSONObject
import java.util.UUID

class SaveMemoryTool(context: Context) : LocalAgentTool {
    override val name = "save_memory"
    override val description = "Save user-approved key/value fact to local Room memory"
    private val dao = SovereignDatabase.get(context).dao()
    override suspend fun run(input: String): String {
        val args = JSONObject(input)
        val key = args.getString("key").trim()
        val value = args.getString("value").trim()
        require(key.length in 1..100 && value.length in 1..2000)
        val id = "fact:" + key
        dao.upsertMemory(MemoryEntity(id, "fact", "$key: $value", null, System.currentTimeMillis()))
        check(dao.memory(id)?.content == "$key: $value")
        return JSONObject().put("saved", true).put("id", id).toString()
    }
}
