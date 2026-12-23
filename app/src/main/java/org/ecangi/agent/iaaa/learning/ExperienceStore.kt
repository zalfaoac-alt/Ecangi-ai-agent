package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * The counts and the owner's rulings, sealed with the phone's key like memory. A file that cannot be opened right now
 * is never replaced. Every day and every ruling is kept (owner's rule: nothing he authorized Eagle to remember is
 * dropped; audit AL-MEM-04). [LearningAnalyst] looks only at its own recent window. He alone can clear the counts.
 */
class ExperienceStore(private val file: File) {
    companion object {
        const val FILE_NAME = "learning_experience.json"
        /** How many counted observations are remembered, so one offered again is not counted again. */
        private const val REMEMBERED = 1000
        /** Backup, the screen and a running request each hold their own store object over the same file. */
        private val LOCK = Any()
        private val TOOL = Regex("[a-zA-Z0-9_]{1,80}")

        fun validTool(name: String) = TOOL.matches(name)
    }

    /** Throws when the file exists and cannot be read; an absent file is an empty state. */
    fun load(): ExperienceState = synchronized(LOCK) {
        var out = ExperienceState()
        SecureJson.read(file) { out = ExperienceCodec.decode(JSONObject(it)) }
        out
    }

    private fun save(s: ExperienceState) {
        file.parentFile?.mkdirs()
        SecureJson.write(file, ExperienceCodec.encode(s).toString())
    }

    /** One finished request of the owner's. */
    fun record(day: LocalDate, part: DayPart, outcomes: Map<String, Outcome>) =
        absorb(listOf(Observation(day, part, outcomes)))

    /**
     * Counts each observation exactly once, all of them in one write or none. [permitted] is asked again right before
     * the file changes; false = it no longer held and nothing was written.
     */
    fun absorb(observations: List<Observation>, permitted: () -> Boolean = { true }): Boolean = synchronized(LOCK) {
        val s = load()
        val fresh = observations.distinctBy { it.id }.filterNot { it.id in s.counted }
        val days = fresh.fold(s.days) { all, o ->
            all + (o.day to (all[o.day] ?: LearningDay()).plus(o.part, o.outcomes.filterKeys(::validTool)))
        }
        // The newest ids are kept, and always the whole of this batch.
        val ids = (s.counted - observations.map { it.id }.toSet()) + observations.map { it.id }
        val kept = ids.toList().takeLast(maxOf(REMEMBERED, observations.size)).toSet()
        val allowed = permitted()
        if (allowed && fresh.isNotEmpty()) save(s.copy(days = days, counted = kept))
        allowed
    }

    fun rule(id: String, ruling: OwnerRuling) = synchronized(LOCK) {
        val s = load()
        save(s.copy(rulings = s.rulings + (id to ruling)))
    }

    /** He wants to see refused suggestions again. Approved rules are untouched. */
    fun reopenRejected(): Int = synchronized(LOCK) {
        val s = load()
        val kept = s.rulings.filterValues { it.ruling != Ruling.REJECTED }
        if (kept.size != s.rulings.size) save(s.copy(rulings = kept))
        s.rulings.size - kept.size
    }

    /** Forgets the counts; his rulings stay, so a refused suggestion does not come back. */
    fun clearCounts() = synchronized(LOCK) { save(load().copy(days = emptyMap())) }

    /**
     * Restore: adds the days and rulings this phone lacks. A day known to both keeps the higher of each count, so
     * nothing either side saw is lost and restoring the same copy again changes nothing. His rulings here win.
     */
    fun mergeFrom(incoming: ExperienceState): Int = synchronized(LOCK) {
        val s = load()
        val days = (s.days.keys + incoming.days.keys).associateWith {
            (s.days[it] ?: LearningDay()).join(incoming.days[it] ?: LearningDay())
        }
        val next = s.copy(days = days, rulings = incoming.rulings + s.rulings)
        if (next != s) save(next)
        (next.days.size - s.days.size) + (next.rulings.size - s.rulings.size)
    }
}
