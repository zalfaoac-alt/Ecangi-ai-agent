package org.ecangi.agent

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.runBlocking
import java.util.UUID

/** Chat persistence uses Room only. No legacy JSON reads or writes. */
class RoomChatRepository(context: Context) {
    private val db: SovereignDatabase
    init {
        SovereignMigration.ensure(context)
        db = SovereignDatabase.get(context)
    }
    private val dao get() = db.dao()

    fun list(): List<Conversation> = runBlocking {
        dao.allConversations().map { Conversation(it.id, it.title, it.updatedAt) }
    }
    fun create(title: String = "New chat"): Conversation = runBlocking {
        val entity = ConversationEntity(UUID.randomUUID().toString(),
            title.take(80), System.currentTimeMillis())
        dao.insertConversation(entity)
        Conversation(entity.id, entity.title, entity.updatedAt)
    }
    fun read(id: String): List<ChatLine> = runBlocking {
        dao.chatLines(id).map { ChatLine(it.role, it.content) }
    }
    fun append(id: String, line: ChatLine) = runBlocking {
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
