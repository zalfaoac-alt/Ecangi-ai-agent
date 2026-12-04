package org.ecangi.agent.iaaa

import java.util.UUID

/**
 * Explicit memory: everything saved is visible and erasable by the owner.
 * Moving an entry to or from trash changes one durable snapshot, never two independent files.
 */
class SovereignMemory(
    private val store: MemoryStore,
    private val trashStore: MemoryStore = store.legacyTrashStore()
) {
    data class Entry(
        val id: String,
        val key: String,
        val value: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    suspend fun remember(key: String, value: String): Entry = store.update(trashStore) { state ->
        val entry = Entry(UUID.randomUUID().toString(), key, value)
        state.copy(active = state.active + entry) to entry
    }

    suspend fun recall(key: String): List<Entry> = store.readState(trashStore).active.filter { it.key == key }

    suspend fun recallAll(): List<Entry> = store.readState(trashStore).active

    internal suspend fun snapshot(): Pair<List<Entry>, List<Entry>> =
        store.readState(trashStore).let { it.active to it.trash }

    private fun moveToTrash(match: (Entry) -> Boolean): Int = store.update(trashStore) { state ->
        val (moving, remaining) = state.active.partition(match)
        state.copy(active = remaining, trash = state.trash + moving) to moving.size
    }

    suspend fun forget(id: String): Boolean = moveToTrash { it.id == id } > 0

    suspend fun forgetKey(key: String): Int = moveToTrash { it.key == key }

    suspend fun clear(): Int = moveToTrash { true }

    suspend fun trashed(): List<Entry> = store.readState(trashStore).trash

    suspend fun restore(id: String): Boolean = store.update(trashStore) { state ->
        val item = state.trash.firstOrNull { it.id == id } ?: return@update state to false
        state.copy(active = state.active + item, trash = state.trash.filterNot { it.id == id }) to true
    }

    suspend fun emptyTrash(): Int = store.purge(trashStore)

    suspend fun count(): Int = store.readState(trashStore).active.size
}
