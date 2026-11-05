package org.ecangi.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Separate, append-only local chat storage; never shares task-engine files. */
class ChatHistoryStore(context: Context) {
    private val file = File(context.filesDir, "ignacio-chat-history-v1.json")
    private val lock = Any()

    fun read(): List<ChatLine> = synchronized(lock) {
        if (!file.exists()) return@synchronized emptyList()
        val data = JSONArray(file.readText(Charsets.UTF_8))
        (0 until data.length()).map { i ->
            val item = data.getJSONObject(i)
            ChatLine(item.getString("role"), item.getString("content"))
        }
    }

    fun append(line: ChatLine) = synchronized(lock) {
        require(line.role == "user" || line.role == "assistant")
        val data = if (file.exists()) JSONArray(file.readText(Charsets.UTF_8)) else JSONArray()
        data.put(JSONObject().put("id", UUID.randomUUID().toString())
            .put("role", line.role).put("content", line.content)
            .put("createdAt", System.currentTimeMillis()))
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(data.toString(), Charsets.UTF_8)
        check(temp.renameTo(file)) { "Failed to persist chat history" }
        UnifiedStateMachine.requireVerifiedWrite(data.toString(), JSONArray(file.readText(Charsets.UTF_8)).toString(), "chat history")
    }
}
