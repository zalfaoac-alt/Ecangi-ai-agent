package org.ecangi.agent.iaaa

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * واجهة الذاكرة الصريحة.
 * القاعدة 0.10: كل ما يُحفظ مرئي، وقابل للمحو.
 */
class SovereignMemory(
    private val store: MemoryStore,
    private val maxEntries: Int = 1000
) {
    data class Entry(
        val id: String,
        val key: String,
        val value: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    private val mutex = Mutex()
    private var entries: MutableList<Entry> = mutableListOf()
    private var loaded = false

    private suspend fun ensureLoaded() {
        if (loaded) return
        mutex.withLock {
            if (!loaded) {
                entries = store.load().toMutableList()
                loaded = true
            }
        }
    }

    suspend fun remember(key: String, value: String): Entry {
        ensureLoaded()
        return mutex.withLock {
            val entry = Entry(UUID.randomUUID().toString(), key, value)
            entries.add(entry)
            while (entries.size > maxEntries) entries.removeAt(0)
            store.save(entries)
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

    suspend fun forget(id: String): Boolean {
        ensureLoaded()
        return mutex.withLock {
            val removed = entries.removeAll { it.id == id }
            if (removed) store.save(entries)
            removed
        }
    }

    suspend fun forgetKey(key: String): Int {
        ensureLoaded()
        return mutex.withLock {
            val before = entries.size
            entries.removeAll { it.key == key }
            val removed = before - entries.size
            if (removed > 0) store.save(entries)
            removed
        }
    }

    suspend fun clear(): Int {
        ensureLoaded()
        return mutex.withLock {
            val count = entries.size
            entries.clear()
            store.save(entries)
            count
        }
    }

    suspend fun count(): Int {
        ensureLoaded()
        return mutex.withLock { entries.size }
    }
}
