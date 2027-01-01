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

    /** What no storage holds yet. It has a lock of its own, so an arrival is known at once, even while one is saved. */
    private val unsaved = mutableListOf<Unsaved>()

    /** The moment an observation exists for Eagle: from here on no copy is called complete without it. */
    fun arrived(seen: Observation, permit: LearningPermit) = synchronized(unsaved) {
        if (unsaved.none { it.seen.id == seen.id }) unsaved += Unsaved(seen, permit)
    }

    private fun authorized(): List<Unsaved> = synchronized(unsaved) {
        unsaved.removeAll { !it.permit.holds() }
        unsaved.toList()
    }

    private fun stored(which: Collection<Unsaved>) = synchronized(unsaved) { unsaved.removeAll(which.toSet()) }

    @Synchronized fun count(store: ExperienceStore, inbox: ExperienceInbox, seen: Observation, permit: LearningPermit) {
        arrived(seen, permit)
        val mine = authorized()
        if (!permit.holds()) return
        try {
            val all = (inbox.load() + mine.map { it.seen }).distinctBy { it.id }   // [seen] is one of mine
            if (store.absorb(all, LearningPermit.gate(mine.map { it.permit }))) {
                stored(mine)
                inbox.remove(all.map { it.id }.toSet())
                MemoryWriteHealth.saved(LEARNING)
            } else secure(inbox)   // one of them was revoked meanwhile; the others are still authorized
        } catch (_: Exception) {
            MemoryWriteHealth.failed(LEARNING)
            secure(inbox)
        }
    }

    @Synchronized fun defer(inbox: ExperienceInbox, seen: Observation, permit: LearningPermit) {
        arrived(seen, permit)
        secure(inbox)
    }

    /** Puts what only this process holds in the inbox. true = every authorized observation is in storage. */
    @Synchronized fun secure(inbox: ExperienceInbox): Boolean {
        try {
            authorized().forEach {
                inbox.add(it.seen, LearningPermit.gate(listOf(it.permit)))
                stored(listOf(it))
            }
        } catch (_: Exception) {
            MemoryWriteHealth.failed(LEARNING)
        }
        return authorized().isEmpty()
    }

    /**
     * Runs [report] only if no authorized observation is without storage, and lets none arrive while it runs. false =
     * there is one that storage refused, and nothing was reported (AL-01-R2).
     */
    @Synchronized fun whenSecured(inbox: ExperienceInbox, report: () -> Unit): Boolean {
        while (secure(inbox)) synchronized(unsaved) {
            if (authorized().isEmpty()) { report(); return true }
        }
        return false
    }

    /** His order to forget the counts covers what still waits to be counted. */
    @Synchronized fun forget(store: ExperienceStore, inbox: ExperienceInbox) {
        synchronized(unsaved) { unsaved.clear() }
        inbox.remove(inbox.load().map { it.id }.toSet())
        store.clearCounts()
    }
}
