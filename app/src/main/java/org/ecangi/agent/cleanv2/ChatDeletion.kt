package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.iaaa.deepmemory.ArchiveHolder
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup

/**
 * Deleting a chat for good. Only a chat already in his trash, only after he confirmed, and with everything Eagle made
 * out of it on this phone: its summary and its search rows (the chat screen drops its unsent words).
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
        if (gone.isEmpty()) return emptyList()
        if (!write(before - gone.toSet())) return null
        val left = read().mapTo(HashSet()) { it.id }
        return gone.takeIf { all -> all.none { it.id in left } }
    }

    /** Returns the chats that are gone, or null when the phone could not do it all. Call it off the main thread. */
    suspend fun forGood(context: Context, shown: List<ChatSession>): List<ChatSession>? {
        val gone = inOrder(shown.filter { it.trashed }, { forgetDerived(context, it) }) { ChatHistoryManager.deleteForGood(context, shown) }
        // His automatic copy is written again without them; a copy that fails is said by the backup's own notice.
        if (!gone.isNullOrEmpty()) MemoryBackup.autoBackup(context)
        return gone
    }

    /**
     * What was made out of a chat goes first: when it cannot go, the chat stays in the trash and he is told, so "deleted"
     * never hides a remainder. It is dropped once more afterwards, for what was made again in between.
     */
    internal fun inOrder(
        leaving: List<ChatSession>, forget: (ChatSession) -> Boolean, delete: () -> List<ChatSession>?
    ): List<ChatSession>? = if (!leaving.map(forget).all { it }) null else delete()?.onEach { forget(it) }

    /** The summary and the search rows are made again from what the chat holds now (nothing, once it is deleted). */
    fun forgetDerived(context: Context, chat: ChatSession): Boolean = listOf(
        runCatching { DeepMemory.summaries(context).remove(chat.everyMessage.mapTo(HashSet()) { it.timestamp.toString() }) },
        runCatching { ArchiveHolder.get(context)?.remove(chat.id) }).all { it.isSuccess }
}
