package org.ecangi.agent
import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.runBlocking
import java.util.UUID

data class Conversation(val id: String, val title: String, val updatedAt: Long)
class ConversationStore(context: Context) {
    private val db: SovereignDatabase
    init { SovereignMigration.ensure(context); db = SovereignDatabase.get(context) }
    private val dao get() = db.dao()
    @Synchronized fun list(): List<Conversation> = runBlocking {
        dao.allConversations().map { Conversation(it.id, it.title, it.updatedAt) }
    }
    @Synchronized fun create(title: String = "New chat"): Conversation = runBlocking {
        val item = ConversationEntity(UUID.randomUUID().toString(), title.take(80), System.currentTimeMillis())
        dao.insertConversation(item)
        Conversation(item.id, item.title, item.updatedAt)
    }
    @Synchronized fun read(id: String): List<ChatLine> = runBlocking {
        dao.chatLines(id).map { ChatLine(it.role, it.content) }
    }
    @Synchronized fun append(id: String, line: ChatLine) {
        require(line.role == "user" || line.role == "assistant")
        runBlocking {
            db.withTransaction {
                val chat = dao.conversation(id) ?: error("Conversation missing")
                dao.insertChatLine(ChatLineEntity(id, dao.chatCount(id) + 1, line.role, line.content))
                dao.updateConversation(chat.copy(updatedAt = System.currentTimeMillis(),
                    title = if (chat.title == "New chat" && line.role == "user") line.content.take(60) else chat.title))
            }
        }
    }
}
