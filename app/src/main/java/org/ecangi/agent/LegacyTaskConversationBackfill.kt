package org.ecangi.agent

import androidx.room.withTransaction

/** Non-destructive, idempotent backfill for tasks created before chatId was persisted.
 *  Historical replies are not fabricated: only stored task requests and state are shown.
 */
object LegacyTaskConversationBackfill {
    private const val LEGACY_CHAT_ID = "00000000-0000-0000-0000-000000000002"
    suspend fun run(db: SovereignDatabase) {
        db.withTransaction {
            val dao = db.dao()
            val orphaned = dao.tasksWithoutChat()
            if (orphaned.isEmpty()) return@withTransaction
            if (dao.conversation(LEGACY_CHAT_ID) == null) {
                dao.insertConversation(ConversationEntity(LEGACY_CHAT_ID, "Legacy Tasks", System.currentTimeMillis()))
            }
            var ordinal = dao.chatCount(LEGACY_CHAT_ID)
            for (task in orphaned) {
                ordinal++
                dao.insertChatLine(ChatLineEntity(LEGACY_CHAT_ID, ordinal, "user", task.request))
                ordinal++
                dao.insertChatLine(ChatLineEntity(LEGACY_CHAT_ID, ordinal, "assistant",
                    "Legacy task status: ${task.state}. Historical assistant reply is not available in the task record."))
                dao.updateTask(task.copy(chatId = LEGACY_CHAT_ID))
            }
            dao.conversation(LEGACY_CHAT_ID)?.let {
                dao.updateConversation(it.copy(updatedAt = System.currentTimeMillis()))
            }
        }
    }
}
