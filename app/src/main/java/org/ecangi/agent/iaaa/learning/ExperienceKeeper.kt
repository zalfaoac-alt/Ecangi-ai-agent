package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.MemoryWriteHealth
import org.ecangi.agent.iaaa.deepmemory.MemoryWriteHealth.Kind.LEARNING

/**
 * An authorized observation ends in one of three places: the counts, the sealed inbox, or (storage refused both) this
 * process with a visible notice. It is never dropped silently and never counted twice. One whose [LearningPermit] ended
 * before it was written is not kept anywhere (audit AL-01); what was already written stays.
 */
internal class ExperienceKeeper {
    private class Unsaved(val seen: Observation, val permit: LearningPermit)

    private val unsaved = mutableListOf<Unsaved>()

    @Synchronized fun count(store: ExperienceStore, inbox: ExperienceInbox, seen: Observation, permit: LearningPermit) =
        LearningPermit.write {
            unsaved.removeAll { !it.permit.holds() }
            if (permit.holds()) try {
                countAll(store, inbox, listOf(seen), permit::holds)
            } catch (_: Exception) {
                MemoryWriteHealth.failed(LEARNING)
                defer(inbox, seen, permit)
            }
        }

    /**
     * Counts what waits; when that is not possible it goes on waiting, and he is told. What reached the inbox was
     * authorized when it was stored; what only this process holds still needs its own permit (AL-01).
     */
    @Synchronized fun settle(store: ExperienceStore, inbox: ExperienceInbox) = LearningPermit.write {
        unsaved.removeAll { !it.permit.holds() }
        try {
            if (unsaved.isNotEmpty() || inbox.load().isNotEmpty())
                countAll(store, inbox, emptyList()) { unsaved.all { it.permit.holds() } }
        } catch (_: Exception) {
            MemoryWriteHealth.failed(LEARNING)
        }
    }

    private fun countAll(store: ExperienceStore, inbox: ExperienceInbox, seen: List<Observation>,
                         permitted: () -> Boolean) {
        val all = inbox.load() + unsaved.map { it.seen } + seen
        if (!store.absorb(all, permitted)) return
        inbox.remove(all.map { it.id }.toSet())
        unsaved.clear()
        MemoryWriteHealth.saved(LEARNING)
    }

    @Synchronized fun defer(inbox: ExperienceInbox, seen: Observation, permit: LearningPermit) = LearningPermit.write {
        unsaved += Unsaved(seen, permit)
        try {
            unsaved.toList().forEach {
                inbox.add(it.seen, it.permit::holds)
                unsaved.remove(it)
            }
        } catch (_: Exception) {
            MemoryWriteHealth.failed(LEARNING)
        }
    }

    /** His order to forget the counts covers what still waits to be counted. */
    @Synchronized fun forget(store: ExperienceStore, inbox: ExperienceInbox) = LearningPermit.write {
        unsaved.clear()
        inbox.remove(inbox.load().map { it.id }.toSet())
        store.clearCounts()
    }
}
