package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.CommitGate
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

    private fun save(s: ExperienceState, gate: CommitGate = CommitGate.ALWAYS): Boolean {
        file.parentFile?.mkdirs()
        return SecureJson.writeWhen(file, ExperienceCodec.encode(s).toString(), gate)
    }

    /** One finished request of the owner's. */
    fun record(day: LocalDate, part: DayPart, outcomes: Map<String, Outcome>) =
        absorb(listOf(Observation(day, part, outcomes)))

    /**
     * Counts each observation exactly once, all of them in one write or none. [gate] decides at the last step of the
     * save; false = it refused and nothing was written.
     */
    fun absorb(observations: List<Observation>, gate: CommitGate = CommitGate.ALWAYS): Boolean = synchronized(LOCK) {
        val s = load()
        val next = s.with(observations)
        next == s || save(next, gate)
    }

    fun rule(id: String, ruling: OwnerRuling) {
        synchronized(LOCK) {
            val s = load()
            save(s.copy(rulings = s.rulings + (id to ruling)))
        }
    }

    /** He wants to see refused suggestions again. Approved rules are untouched. */
    fun reopenRejected(): Int = synchronized(LOCK) {
        val s = load()
        val kept = s.rulings.filterValues { it.ruling != Ruling.REJECTED }
        if (kept.size != s.rulings.size) save(s.copy(rulings = kept))
        s.rulings.size - kept.size
    }

    /** Forgets the counts and what they were made of. Names and rulings stay, so nothing comes back by itself. */
    fun clearCounts() {
        synchronized(LOCK) {
            val s = load()
            save(s.copy(days = emptyMap(), counted = s.counted.copy(what = emptyMap())))
        }
    }

    /** Restore: adds what this phone lacks, see [ExperienceState.join]. The same copy again changes nothing. */
    fun mergeFrom(incoming: ExperienceState): Int = synchronized(LOCK) {
        val s = load()
        val next = s.join(incoming)
        if (next != s) save(next)
        (next.days.size - s.days.size) + (next.rulings.size - s.rulings.size)
    }
}
