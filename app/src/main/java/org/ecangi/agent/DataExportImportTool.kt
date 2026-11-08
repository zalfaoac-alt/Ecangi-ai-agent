package org.ecangi.agent

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * User-selected Storage Access Framework backup. The user chooses Downloads through
 * ACTION_CREATE_DOCUMENT / ACTION_OPEN_DOCUMENT; no broad storage permission required.
 * Export is plaintext JSON: treat the exported file as sensitive.
 */
class DataExportImportTool(private val context: Context) {
    private val db get() = SovereignDatabase.get(context)
    private fun digest(data: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(data).joinToString("") { "%02x".format(it) }

    suspend fun export(uri: Uri): String = withContext(Dispatchers.IO) {
        SovereignMigration.ensure(context)
        val dao = db.dao()
        val payload = JSONObject().put("format", "ignacio-room-backup-v1")
        val tasks = JSONArray()
        dao.allTasks().first().forEach { t ->
            tasks.put(JSONObject().put("id", t.id).put("request", t.request).put("state", t.state)
                .put("createdAt", t.createdAt).put("updatedAt", t.updatedAt).put("error", t.error))
        }
        payload.put("tasks", tasks)
        val events = JSONArray()
        dao.allTaskEvents().forEach { e ->
            events.put(JSONObject().put("taskId", e.taskId).put("ordinal", e.ordinal)
                .put("type", e.type).put("at", e.at).put("detail", e.detail))
        }
        payload.put("events", events)
        val chats = JSONArray()
        dao.allConversations().first().forEach { c ->
            val lines = JSONArray()
            dao.chatLines(c.id).first().forEach { l ->
                lines.put(JSONObject().put("role", l.role).put("content", l.content))
            }
            chats.put(JSONObject().put("id", c.id).put("title", c.title)
                .put("updatedAt", c.updatedAt).put("lines", lines))
        }
        payload.put("conversations", chats)
        val notes = JSONArray()
        dao.allNotes().forEach { n ->
            notes.put(JSONObject().put("id", n.id).put("createdAt", n.createdAt).put("text", n.text))
        }
        payload.put("notes", notes)
        val memories = JSONArray()
        dao.allMemories().forEach { m ->
            memories.put(JSONObject().put("id", m.id).put("kind", m.kind)
                .put("content", m.content).put("sourceId", m.sourceId).put("createdAt", m.createdAt))
        }
        payload.put("memories", memories)
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        check(bytes.size <= 50_000_000) { "Backup exceeds 50 MB" }
        val hash = digest(bytes)
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes); it.flush() }
            ?: error("Cannot open selected backup destination")
        // Verify the exported bytes through the selected document provider.
        val saved = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot verify exported document")
        check(digest(saved) == hash) { "Export verification failed" }
        "Export verified SHA-256: $hash"
    }

    suspend fun import(uri: Uri): String = withContext(Dispatchers.IO) {
        SovereignMigration.ensure(context)
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count == -1) break
                if (count == 0) continue
                total += count
                check(total <= 50_000_000) { "Backup too large" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("Cannot open selected backup")
        check(bytes.size <= 50_000_000) { "Backup too large" }
        val root = JSONObject(String(bytes, Charsets.UTF_8))
        require(root.getString("format") == "ignacio-room-backup-v1") { "Unsupported backup format" }
        val tasks = root.getJSONArray("tasks")
        val events = root.getJSONArray("events")
        val chats = root.getJSONArray("conversations")
        val notes = root.getJSONArray("notes")
        val memories = root.getJSONArray("memories")
        val taskRows = (0 until tasks.length()).map { i -> tasks.getJSONObject(i).let {
            TaskStateEntity(it.getString("id"), it.getString("request"), it.getString("state"),
                it.getString("createdAt"), it.getString("updatedAt"), it.optString("error").takeUnless { v -> v.isEmpty() || v == "null" })
        } }
        val eventRows = (0 until events.length()).map { i -> events.getJSONObject(i).let {
            TaskEventEntity(it.getString("taskId"), it.getInt("ordinal"), it.getString("type"),
                it.getString("at"), it.getString("detail"))
        } }
        val chatRows = (0 until chats.length()).map { i -> chats.getJSONObject(i).let { c ->
            val lines = c.getJSONArray("lines")
            ConversationEntity(c.getString("id"), c.getString("title"), c.getLong("updatedAt")) to
                (0 until lines.length()).map { j -> lines.getJSONObject(j).let {
                    ChatLineEntity(c.getString("id"), j + 1, it.getString("role"), it.getString("content"))
                } }
        } }
        val noteRows = (0 until notes.length()).map { i -> notes.getJSONObject(i).let {
            NoteEntity(it.getString("id"), it.getString("createdAt"), it.getString("text"))
        } }
        val memoryRows = (0 until memories.length()).map { i -> memories.getJSONObject(i).let {
            MemoryEntity(it.getString("id"), it.getString("kind"), it.getString("content"),
                it.optString("sourceId").takeUnless { v -> v.isEmpty() || v == "null" }, it.getLong("createdAt"))
        } }
        require(taskRows.map { it.id }.distinct().size == taskRows.size)
        require(chatRows.map { it.first.id }.distinct().size == chatRows.size)
        require(noteRows.map { it.id }.distinct().size == noteRows.size)
        require(eventRows.all { e -> taskRows.any { it.id == e.taskId } })
        db.withTransaction {
            val dao = db.dao()
            // Fail closed: never silently merge, overwrite, or erase existing user data.
            check(dao.totalTasks() == 0 && dao.allConversations().first().isEmpty() &&
                dao.noteCount() == 0 && dao.allMemories().isEmpty() &&
                dao.allTaskEvents().isEmpty()) { "Import requires an empty database; existing data preserved" }
            taskRows.forEach { dao.insertTask(it) }
            eventRows.forEach { dao.insertEvent(it) }
            chatRows.forEach { (chat, lines) ->
                dao.insertConversation(chat)
                lines.forEach { dao.insertChatLine(it) }
            }
            noteRows.forEach { dao.insertNote(it) }
            memoryRows.forEach { dao.upsertMemory(it) }
            check(dao.totalTasks() == taskRows.size)
            check(dao.allTaskEvents().size == eventRows.size)
            check(dao.allConversations().first().size == chatRows.size)
            check(dao.noteCount() == noteRows.size)
            check(dao.allMemories().size == memoryRows.size)
        }
        "Import verified: ${taskRows.size} tasks, ${chatRows.size} chats, ${noteRows.size} notes"
    }
}
