package org.ecangi.agent.iaaa.learning

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * The one indivisible step that makes a save current, and what Stop may say about it (audit AL-01-R1). Each step is an
 * object of its own: what is awaited is that step and no other, and only that step can report that it has ended. It
 * does so before it lets the next one in, so a writer that is done can never speak for the one after it.
 */
internal class LastStep(private val waitMs: Long, private val lock: ReentrantLock = ReentrantLock()) {
    private class Step { var ended = false }

    @Volatile private var current: Step? = null
    private val notes = Any()
    private var awaited: Step? = null
    private val shown = MutableStateFlow(false)

    /** true while a step that was allowed before Stop, or before the switch, has still not ended. */
    val unresolved: StateFlow<Boolean> = shown

    /** Runs [step] if [allowed] still says so at that moment. */
    fun commit(allowed: () -> Boolean, step: () -> Unit): Boolean {
        lock.lock()
        val mine = Step()
        try {
            current = mine
            return allowed().also { if (it) step() }
        } finally {
            current = null
            ended(mine)
            lock.unlock()
        }
    }

    /**
     * Called after permission was revoked. true = nothing allowed before it is in its last step. A step that begins
     * later asks for its permission later, and gets none. false = one is, and [unresolved] says so until that one ends.
     */
    fun settle(): Boolean = free() || current?.let(::await) != true

    /** false = it ended meanwhile. */
    private fun await(step: Step): Boolean = synchronized(notes) {
        if (!step.ended) { awaited = step; shown.value = true }
        !step.ended
    }

    private fun ended(step: Step) = synchronized(notes) {
        step.ended = true
        if (awaited === step) { awaited = null; shown.value = false }
    }

    private fun free(): Boolean = try {
        lock.tryLock(waitMs, TimeUnit.MILLISECONDS).also { if (it) lock.unlock() }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
}
