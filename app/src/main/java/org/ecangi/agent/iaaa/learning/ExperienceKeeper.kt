package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.MemoryWriteHealth
import org.ecangi.agent.iaaa.deepmemory.MemoryWriteHealth.Kind.LEARNING

/**
 * An observation ends in one of three places: the counts, the sealed inbox, or (storage refused both) this process with
 * a visible notice. It is never dropped silently and never counted twice.
 */
internal class ExperienceKeeper {
    private val unsaved = mutableListOf<Observation>()

    @Synchronized fun count(store: ExperienceStore, inbox: ExperienceInbox, seen: Observation) {
        try {
            countAll(store, inbox, listOf(seen))
        } catch (_: Exception) {
            MemoryWriteHealth.failed(LEARNING)
            defer(inbox, seen)
        }
    }

    /** Counts what waits; when that is not possible it goes on waiting, and he is told. */
    @Synchronized fun settle(store: ExperienceStore, inbox: ExperienceInbox) {
        try {
            if (unsaved.isNotEmpty() || inbox.load().isNotEmpty()) countAll(store, inbox, emptyList())
        } catch (_: Exception) {
            MemoryWriteHealth.failed(LEARNING)
        }
    }

    private fun countAll(store: ExperienceStore, inbox: ExperienceInbox, seen: List<Observation>) {
        val all = inbox.load() + unsaved + seen
        store.absorb(all)
        inbox.remove(all.map { it.id }.toSet())
        unsaved.clear()
        MemoryWriteHealth.saved(LEARNING)
    }

    @Synchronized fun defer(inbox: ExperienceInbox, seen: Observation) {
        unsaved += seen
        try {
            unsaved.toList().forEach { inbox.add(it); unsaved.remove(it) }
        } catch (_: Exception) {
            MemoryWriteHealth.failed(LEARNING)
        }
    }
}
