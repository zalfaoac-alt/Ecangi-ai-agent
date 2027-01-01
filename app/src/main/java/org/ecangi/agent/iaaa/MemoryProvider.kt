package org.ecangi.agent.iaaa

import java.io.File

/**
 * Singleton for SovereignMemory with lazy init.
 * No Application class needed: callers use getOrInit(fileProvider).
 * Thread-safe via double-checked locking.
 */
object MemoryProvider {
    @Volatile private var instance: SovereignMemory? = null

    /**
     * Returns the singleton, initializing it on first call.
     * fileProvider is called only once, on first init.
     */
    fun getOrInit(fileProvider: () -> File): SovereignMemory {
        return instance ?: synchronized(this) {
            instance ?: fileProvider().let { file ->
                SovereignMemory(MemoryStore(file),
                    MemoryStore(java.io.File(file.parentFile, file.nameWithoutExtension + "_trash.json")))
            }.also { instance = it }
        }
    }

    /** For code paths that must NOT trigger init (e.g. UI read before first write). */
    fun peek(): SovereignMemory? = instance

    /** For tests only. Resets the singleton. */
    internal fun resetForTests() {
        synchronized(this) { instance = null }
    }
}
