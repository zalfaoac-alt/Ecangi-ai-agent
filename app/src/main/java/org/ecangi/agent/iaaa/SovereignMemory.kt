package org.ecangi.agent.iaaa

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/**
 * Explicit memory: everything saved is visible and erasable by the owner.
 * No size limit and no silent eviction. Deleting moves entries to a trash the owner can restore
 * from; only "empty trash", an explicit owner command, deletes for good.
 */
class SovereignMemory(
    private val store: MemoryStore,
    private val trashStore: MemoryStore = MemoryStore(File.createTempFile("memory-trash-", ".json").also { it.delete() })
) {
    data class Entry(
        val id: String,
        val key: String,
        val value: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    private val mutex = Mutex()
    private var entries: MutableList<Entry> = mutableListOf()
    private var trash: MutableList<Entry> = mutableListOf()
    @Volatile private var loaded = false

    private suspend fun ensureLoaded() {
        if (loaded) return
        mutex.withLock {
            if (!loaded) {
                val savedEntries = store.load().toMutableList()
                val savedTrash = trashStore.load().toMutableList()
                entries = savedEntries
                trash = savedTrash
                loaded = true
            }
        }
    }

    suspend fun remember(key: String, value: String): Entry {
        ensureLoaded()
        return mutex.withLock {
            val entry = Entry(UUID.randomUUID().toString(), key, value)
            val next = (entries + entry).toMutableList()
            store.save(next)
            entries = next
            entry
        }
    }

    suspend fun recall(key: String): List<Entry> {
        ensureLoaded()
        return mutex.withLock { entries.filter { it.key == key } }
    }

    suspend fun recallAll(): List<Entry> {
        ensureLoaded()
        return mutex.withLock { entries.toList() }
    }

    /** Moves matching entries to the trash; returns how many moved. */
    private fun moveToTrash(match: (Entry) -> Boolean): Int {
        val moving = entries.filter(match)
        if (moving.isEmpty()) return 0
        // Trash first: a crash in between leaves a duplicate, never a loss.
        val nextTrash = (trash + moving).distinctBy { it.id }.toMutableList()
        val nextEntries = (entries - moving.toSet()).toMutableList()
        trashStore.save(nextTrash)
        trash = nextTrash
        store.save(nextEntries)
        entries = nextEntries
        return moving.size
    }

    suspend fun forget(id: String): Boolean {
        ensureLoaded()
        return mutex.withLock { moveToTrash { it.id == id } > 0 }
    }

    suspend fun forgetKey(key: String): Int {
        ensureLoaded()
        return mutex.withLock { moveToTrash { it.key == key } }
    }

    suspend fun clear(): Int {
        ensureLoaded()
        return mutex.withLock { moveToTrash { true } }
    }

    suspend fun trashed(): List<Entry> {
        ensureLoaded()
        return mutex.withLock { trash.toList() }
    }

    suspend fun restore(id: String): Boolean {
        ensureLoaded()
        return mutex.withLock {
            val item = trash.firstOrNull { it.id == id } ?: return@withLock false
            val nextEntries = (entries + item).distinctBy { it.id }.toMutableList()
            val nextTrash = (trash - item).toMutableList()
            store.save(nextEntries)
            entries = nextEntries
            trashStore.save(nextTrash)
            trash = nextTrash
            true
        }
    }

    /** Explicit local trash purge. Separately retained exports and quarantined copies are not modified. */
    suspend fun emptyTrash(): Int {
        ensureLoaded()
        return mutex.withLock {
            val count = trash.size
            trashStore.emptyWithPredecessor()
            trash = mutableListOf()
            count
        }
    }

    suspend fun count(): Int {
        ensureLoaded()
        return mutex.withLock { entries.size }
    }
}
