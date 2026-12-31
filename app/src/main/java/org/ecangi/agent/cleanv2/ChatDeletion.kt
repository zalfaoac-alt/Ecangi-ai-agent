package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup

/**
 * Deleting a chat for good. Only a chat already in his trash, only after he confirmed, and with everything Eagle made
 * out of it on this phone: its summary, its search rows and its background researches (the chat screen drops its unsent words).
 */
internal object ChatDeletion {
    /**
     * Pure: the chats that were deleted, or null when nothing could be written. A chat that left the trash, or whose
     * trash decision changed since the screen was drawn, is kept.
     */
    fun commit(shown: List<ChatSession>, read: () -> List<ChatSession>, write: (List<ChatSession>) -> Boolean): List<ChatSession>? {
        val before = read()
        val gone = before.filter { old ->
            old.trashed && shown.any { it.id == old.id && it.trashed && it.trashRevision == old.trashRevision }
        }
        if (gone.isEmpty() || !write(before - gone.toSet())) return gone.takeIf { it.isEmpty() }
        val left = read().mapTo(HashSet()) { it.id }
        return gone.takeIf { all -> all.none { it.id in left } }
    }

    /** Returns the chats that are gone, or null when the phone could not do it all. Call it off the main thread. */
    suspend fun forGood(context: Context, shown: List<ChatSession>): List<ChatSession>? {
        val rests = ChatLeftovers(context)
        val gone = inOrder(shown.filter { it.trashed }, rests::expect, { ChatLeftovers.settle(context) }) {
            ChatHistoryManager.deleteForGood(context, shown)
        }
        // His automatic copy is written again without them; a copy that fails is said by the backup's own notice.
        if (!gone.isNullOrEmpty()) MemoryBackup.autoBackup(context)
        return gone
    }

    /**
     * What will have to go with the chats is written down first; when that fails, nothing is deleted. After the deletion
     * it is dropped, and what could not go stays written down until it is ([ChatLeftovers]).
     */
    internal fun inOrder(
        leaving: List<ChatSession>, expect: (List<ChatSession>) -> Boolean, settle: () -> Unit, delete: () -> List<ChatSession>?
    ): List<ChatSession>? {
        synchronized(ChatLeftovers) {
            if (!expect(leaving)) return null
            return try { delete() } finally { settle() }
        }
    }

    /** The summary and the search rows are made again from what the chat holds now (nothing, once it is deleted). */
    fun forgetDerived(context: Context, chat: ChatSession): Boolean = ChatLeftovers.forget(context,
        ChatLeftovers.Rest(chat.id, chat.everyMessage.mapTo(HashSet()) { it.timestamp.toString() }))
}
