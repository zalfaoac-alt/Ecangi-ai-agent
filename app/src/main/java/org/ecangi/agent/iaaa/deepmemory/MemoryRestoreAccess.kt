package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps ordinary memory work outside an active or unfinished restoration, and nothing else: ordinary operations never
 * refuse each other (audit AL-MEM-05; one shared Mutex used to make the second of two fall back as if a restore ran).
 *
 * - Reads ([localOr]) run side by side; each store guards its own data.
 * - Changes ([change]) wait their turn, one after the other, and wait for a running restore to end.
 * - A restore ([exclusive]) lets the operations inside finish, admits no new one, then runs alone. So neither side can
 *   starve the other.
 * Lock order: changes, then this gate, then a store's own lock. A restore never takes the changes lock: no cycle.
 */
internal class MemoryRestoreAccess {
    private data class Gate(val inside: Int = 0, val restoring: Boolean = false)

    private val gate = MutableStateFlow(Gate())
    private val restores = Mutex()
    private val changes = Mutex()

    suspend fun <T> exclusive(block: suspend () -> T): T = restores.withLock {
        set { it.copy(restoring = true) }
        try {
            gate.first { it.inside == 0 }
            EvidenceOrder.changing { block() }
        } finally {
            set { it.copy(restoring = false) }
        }
    }

    private fun set(next: (Gate) -> Gate) {
        while (true) { val now = gate.value; if (gate.compareAndSet(now, next(now))) return }
    }

    @PublishedApi internal fun enter(): Boolean {
        while (true) {
            val now = gate.value
            if (now.restoring) return false
            if (gate.compareAndSet(now, now.copy(inside = now.inside + 1))) return true
        }
    }

    @PublishedApi internal fun leave() = set { it.copy(inside = it.inside - 1) }

    /** Never waits: [fallback] only while a restore is running, waiting to run, or unfinished. */
    inline fun <T> localOr(pending: () -> Boolean, fallback: T, block: () -> T): T {
        if (!enter()) return fallback
        return try {
            if (pending()) fallback else block()
        } finally {
            leave()
        }
    }

    /** Waits instead of refusing; [unfinished] only when an interrupted restore needs the owner first. */
    suspend fun <T> change(pending: () -> Boolean, unfinished: T, block: suspend () -> T): T = changes.withLock {
        while (!enter()) gate.first { !it.restoring }
        try {
            if (pending()) unfinished else block()
        } finally {
            leave()
        }
    }
}
