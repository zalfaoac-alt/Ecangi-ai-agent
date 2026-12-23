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
                val all = inbox.load() + unsaved.map { it.seen } + seen
                if (store.absorb(all, permit::holds)) {
                    inbox.remove(all.map { it.id }.toSet())
                    unsaved.clear()
                    MemoryWriteHealth.saved(LEARNING)
                }
            } catch (_: Exception) {
                MemoryWriteHealth.failed(LEARNING)
                defer(inbox, seen, permit)
            }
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
