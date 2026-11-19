package org.ecangi.agent

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** Chat persistence uses Room only. No legacy JSON reads or writes. */
class RoomChatRepository(context: Context, private val db: SovereignDatabase = SovereignDatabase.get(context)) {
    private val dao get() = db.dao()

    fun list(): Flow<List<Conversation>> = dao.allConversations().map { rows -> rows.map { Conversation(it.id, it.title, it.updatedAt) } }
    suspend fun create(title: String = "New chat"): Conversation = withContext(Dispatchers.IO) {
        val entity = ConversationEntity(UUID.randomUUID().toString(),
            title.take(80), System.currentTimeMillis())
        dao.insertConversation(entity)
        Conversation(entity.id, entity.title, entity.updatedAt)
    }
    suspend fun rename(id: String, title: String) = withContext(Dispatchers.IO) {
        val clean = title.trim().take(80)
        require(clean.isNotEmpty()) { "Conversation title is required" }
        val old = dao.conversation(id) ?: error("Conversation not found")
        dao.updateConversation(old.copy(title = clean,
            updatedAt = System.currentTimeMillis()))
    }

    fun read(id: String): Flow<List<ChatLine>> = dao.chatLines(id).map { rows -> rows.map { ChatLine(it.role, it.content) } }
    suspend fun append(id: String, line: ChatLine) = withContext(Dispatchers.IO) {
        require(line.role == "user" || line.role == "assistant")
        db.withTransaction {
            val current = dao.conversation(id) ?: error("Missing chat")
            dao.insertChatLine(ChatLineEntity(id, dao.chatCount(id) + 1,
                line.role, line.content))
            dao.updateConversation(current.copy(
                updatedAt = System.currentTimeMillis(),
                title = if (current.title == "New chat" && line.role == "user")
                    line.content.take(60) else current.title
            ))
        }
    }
}
