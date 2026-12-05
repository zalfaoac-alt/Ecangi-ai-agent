package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Keeps synchronous local projections outside an active or unfinished restoration. */
internal class MemoryRestoreAccess {
    private val restore = Mutex()

    suspend inline fun <T> exclusive(block: () -> T): T = restore.withLock(action = block)

    inline fun <T> localOr(pending: () -> Boolean, fallback: T, block: () -> T): T {
        if (!restore.tryLock()) return fallback
        return try {
            if (pending()) fallback else block()
        } finally {
            restore.unlock()
        }
    }
}
