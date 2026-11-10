package org.ecangi.agent
import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

data class Conversation(val id: String, val title: String, val updatedAt: Long)
class ConversationStore(context: Context) {
    private val db: SovereignDatabase
    init { db = SovereignDatabase.get(context) }
    private val dao get() = db.dao()
    suspend fun list(): List<Conversation> = withContext(Dispatchers.IO) {
        dao.allConversations().first().map { Conversation(it.id, it.title, it.updatedAt) }
    }
    suspend fun create(title: String = "New chat"): Conversation = withContext(Dispatchers.IO) {
        val item = ConversationEntity(UUID.randomUUID().toString(), title.take(80), System.currentTimeMillis())
        dao.insertConversation(item)
        Conversation(item.id, item.title, item.updatedAt)
    }
    suspend fun read(id: String): List<ChatLine> = withContext(Dispatchers.IO) {
        dao.chatLines(id).first().map { ChatLine(it.role, it.content) }
    }
    suspend fun append(id: String, line: ChatLine) {
        require(line.role == "user" || line.role == "assistant")
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val chat = dao.conversation(id) ?: error("Conversation missing")
                dao.insertChatLine(ChatLineEntity(id, dao.chatCount(id) + 1, line.role, line.content))
                dao.updateConversation(chat.copy(updatedAt = System.currentTimeMillis(),
                    title = if (chat.title == "New chat" && line.role == "user") line.content.take(60) else chat.title))
            }
        }
    }
}
