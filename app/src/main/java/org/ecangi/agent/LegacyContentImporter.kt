package org.ecangi.agent
import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

class LegacyContentImporter(private val context: Context, private val db: SovereignDatabase) {
    suspend fun importExisting() = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "conversations-v2")
        val index = File(root, "index.json")
        val legacy = File(context.filesDir, "ignacio-chat-history-v1.json")
        val notes = File(context.filesDir, "ignacio-agent-notes.json")
        val chats = mutableListOf<Pair<ConversationEntity, List<ChatLineEntity>>>()
        if (index.exists()) {
            val entries = JSONArray(index.readText(Charsets.UTF_8))
            for (i in 0 until entries.length()) {
                val entry = entries.getJSONObject(i)
                val id = entry.getString("id")
                require(id.matches(Regex("[a-f0-9-]{36}")))
                val source = File(root, "$id.json")
                check(source.isFile) { "Missing chat file: $id" }
                val lines = JSONArray(source.readText(Charsets.UTF_8))
                chats.add(ConversationEntity(id, entry.getString("title"), entry.getLong("updatedAt")) to
                    (0 until lines.length()).map { j ->
                        val item = lines.getJSONObject(j)
                        ChatLineEntity(id, j + 1, item.getString("role"), item.getString("content"))
                    })
            }
        } else if (legacy.exists()) {
            val id = "00000000-0000-0000-0000-000000000001"
            val lines = JSONArray(legacy.readText(Charsets.UTF_8))
            chats.add(ConversationEntity(id, "Previous conversation", legacy.lastModified()) to
                (0 until lines.length()).map { j ->
                    val item = lines.getJSONObject(j)
                    ChatLineEntity(id, j + 1, item.getString("role"), item.getString("content"))
                })
        }
        val noteRows = if (notes.exists()) {
            val array = JSONArray(notes.readText(Charsets.UTF_8))
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                NoteEntity(item.getString("id"), item.getString("createdAt"), item.getString("text"))
            }
        } else emptyList()
        require(chats.map { it.first.id }.distinct().size == chats.size)
        require(noteRows.map { it.id }.distinct().size == noteRows.size)
        db.withTransaction {
            val dao = db.dao()
            if (dao.marker("content-json-v1") == null) {
                check(dao.allConversations().first().isEmpty() && dao.noteCount() == 0)
                chats.forEach { (chat, lines) ->
                    dao.insertConversation(chat)
                    lines.forEach { dao.insertChatLine(it) }
                    check(dao.chatCount(chat.id) == lines.size)
                }
                noteRows.forEach { dao.insertNote(it) }
                check(dao.noteCount() == noteRows.size)
                check(dao.allConversations().first().size == chats.size)
                dao.mark(MigrationMarkerEntity("content-json-v1", "imported"))
            }
        }
    }
}
