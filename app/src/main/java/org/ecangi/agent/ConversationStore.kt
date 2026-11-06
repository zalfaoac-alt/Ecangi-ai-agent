package org.ecangi.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Conversation(val id: String, val title: String, val updatedAt: Long)

/** Local conversations, independent of the persistent task database. */
class ConversationStore(context: Context) {
    private val root = File(context.filesDir, "conversations-v2").apply { mkdirs() }
    private val legacy = File(context.filesDir, "ignacio-chat-history-v1.json")
    private val index = File(root, "index.json")

    private fun atomicWrite(target: File, data: String) {
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.writeText(data, Charsets.UTF_8)
        check(temp.renameTo(target)) { "Unable to persist ${target.name}" }
    }
    private fun entries(): JSONArray = if (index.exists()) JSONArray(index.readText()) else JSONArray()
    private fun saveEntries(data: JSONArray) = atomicWrite(index, data.toString())
    private fun conversationFile(id: String): File {
        require(Regex("[a-f0-9-]{36}").matches(id))
        return File(root, "$id.json")
    }

    @Synchronized fun list(): List<Conversation> {
        migrateLegacy()
        val data = entries()
        return (0 until data.length()).map { data.getJSONObject(it) }.map {
            Conversation(it.getString("id"), it.getString("title"), it.getLong("updatedAt"))
        }.sortedByDescending { it.updatedAt }
    }
    @Synchronized fun create(title: String = "New chat"): Conversation {
        val chat = Conversation(UUID.randomUUID().toString(), title.take(80), System.currentTimeMillis())
        atomicWrite(conversationFile(chat.id), "[]")
        val data = entries()
        data.put(JSONObject().put("id", chat.id).put("title", chat.title).put("updatedAt", chat.updatedAt))
        saveEntries(data)
        return chat
    }
    @Synchronized fun read(id: String): List<ChatLine> {
        val file = conversationFile(id)
        if (!file.exists()) return emptyList()
        val data = JSONArray(file.readText())
        return (0 until data.length()).map { i ->
            val item = data.getJSONObject(i)
            ChatLine(item.getString("role"), item.getString("content"))
        }
    }
    @Synchronized fun append(id: String, line: ChatLine) {
        require(line.role == "user" || line.role == "assistant")
        val file = conversationFile(id)
        check(file.exists()) { "Conversation missing" }
        val data = JSONArray(file.readText())
        data.put(JSONObject().put("role", line.role).put("content", line.content))
        atomicWrite(file, data.toString())
        val all = entries()
        for (i in 0 until all.length()) {
            val entry = all.getJSONObject(i)
            if (entry.getString("id") == id) {
                entry.put("updatedAt", System.currentTimeMillis())
                if (entry.getString("title") == "New chat" && line.role == "user") {
                    entry.put("title", line.content.take(60))
                }
                break
            }
        }
        saveEntries(all)
    }
    private fun migrateLegacy() {
        if (index.exists()) return
        if (!legacy.exists()) { saveEntries(JSONArray()); return }
        val original = JSONArray(legacy.readText())
        val chat = create("Previous conversation")
        atomicWrite(conversationFile(chat.id), original.toString())
        // Keep legacy data untouched as a recovery copy.
    }
}
