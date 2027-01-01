package org.ecangi.agent.iaaa.deepmemory

import java.util.concurrent.atomic.AtomicLong

/**
 * Puts an alert and the changes that would make it untrue in one order: an alert goes out either before a change
 * begins or not at all. A change (a promise, the radar state, a fact, a restore) announces itself before it touches
 * storage and again when it ended. The lock is held only for that announcement, so an alert, and a Stop waiting for
 * it, never waits for storage. It is taken last by everyone and nothing is locked under it by a change: no cycle.
 */
internal object EvidenceOrder {
    /** Changes with every write of the owner's facts. */
    val facts = AtomicLong()
    private val lock = Any()
    private var running = 0

    /** Runs [change]; [revision] differs from the moment it begins, and again once it ended, also when it failed. */
    inline fun <T> changing(revision: AtomicLong? = null, change: () -> T): T {
        announce(1, revision)
        try { return change() } finally { announce(-1, revision) }
    }

    @PublishedApi internal fun announce(step: Int, revision: AtomicLong?) {
        synchronized(lock) { running += step; revision?.incrementAndGet() }
    }

    /** False, and nothing is published, while a change runs or when [unchanged] says so. No change begins meanwhile. */
    fun publish(unchanged: () -> Boolean, send: () -> Unit): Boolean = synchronized(lock) {
        (running == 0 && unchanged()).also { if (it) send() }
    }
}
