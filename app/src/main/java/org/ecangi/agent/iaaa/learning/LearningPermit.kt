package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * One chat request's right to be learned from (audit AL-01). It is taken before the first tool runs and belongs to that
 * request only: a Stop or a switch-off ends it for good, even if he resumes or switches on again a moment later.
 */
internal class LearningPermit(private val current: () -> Boolean) {
    /** Takes no lock, so it can be asked while a write is under way and Stop or the switch is waiting for it. */
    fun holds(): Boolean = current()

    companion object {
        /** Stop never waits longer than this for storage that hangs. */
        private const val SETTLE_MS = 2_000L
        private val writing = ReentrantLock()

        /** null when learning is off or Stop is on: that request teaches nothing. */
        fun of(registry: ModuleRegistry?): LearningPermit? {
            val operation = registry?.operationGeneration(LearningModule.ID) ?: return null
            return LearningPermit {
                !ScreenPolicy.stopped.get() && registry.stillCurrent(LearningModule.ID, operation)
            }.takeIf { it.holds() }
        }

        /** Every write of an observation runs in here and asks [holds] again right before the file changes. */
        fun <T> write(block: () -> T): T = writing.withLock(block)

        /**
         * Stop and the switch call this after revoking: a write that had already begun ends first, and no other can
         * begin. So nothing about him is written after he was told that it stopped.
         */
        fun settle() {
            try {
                if (writing.tryLock(SETTLE_MS, TimeUnit.MILLISECONDS)) writing.unlock()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }
}
