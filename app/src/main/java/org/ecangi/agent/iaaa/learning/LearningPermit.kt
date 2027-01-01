package org.ecangi.agent.iaaa.learning

import kotlinx.coroutines.flow.StateFlow
import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/**
 * One chat request's right to be learned from (audit AL-01). It is taken before the first tool runs and belongs to that
 * request only: a Stop or a switch-off ends it for good, even if he resumes or switches on again a moment later.
 */
internal class LearningPermit(private val current: () -> Boolean) {
    /** Takes no lock, so it can be asked while Stop or the switch is waiting for the last step of a write. */
    fun holds(): Boolean = current()

    companion object {
        /** Only one rename is ever waited for; Stop never waits longer than this, whatever storage does. */
        private const val SETTLE_MS = 250L
        private val last = LastStep(SETTLE_MS)

        /**
         * True after Stop or the switch returned while the last step of one save, allowed before it, was still in the
         * hands of storage. Until that step ends, stopping is shown as not complete (AL-01-R1).
         */
        val unresolved: StateFlow<Boolean> = last.unresolved

        /** null when learning is off or Stop is on: that request teaches nothing. */
        fun of(registry: ModuleRegistry?): LearningPermit? {
            val operation = registry?.operationGeneration(LearningModule.ID) ?: return null
            return LearningPermit {
                !ScreenPolicy.stopped.get() && registry.stillCurrent(LearningModule.ID, operation)
            }.takeIf { it.holds() }
        }

        /** The permission and the step that makes a save current are one: none can be revoked between the two. */
        fun gate(permits: List<LearningPermit>) =
            CommitGate { step -> last.commit({ permits.all { it.holds() } }, step) }

        /**
         * Stop and the switch call this after revoking. A save that has not reached its last step can no longer take
         * effect, however long storage hangs. true = none is in its last step either, so nothing more will change.
         */
        fun settle(): Boolean = last.settle()
    }
}
