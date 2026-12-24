package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * The counts and the owner's rulings, sealed with the phone's key like memory. A file that cannot be opened right now
 * is never replaced. Days older than [KEEP_DAYS] are dropped when a new request is recorded; rulings are kept.
 */
class ExperienceStore(private val file: File) {
    companion object {
        const val FILE_NAME = "learning_experience.json"
        const val KEEP_DAYS = 120L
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
    fun record(day: LocalDate, part: DayPart, outcomes: Map<String, Outcome>) = synchronized(LOCK) {
        val s = load()
        val kept = s.days.filterKeys { it > day.minusDays(KEEP_DAYS) }
        val safe = outcomes.filterKeys(::validTool)
        save(s.copy(days = kept + (day to (s.days[day] ?: LearningDay()).plus(part, safe))))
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

    /** Restore: adds the days and rulings this phone lacks; what is already here always wins. */
    fun mergeFrom(incoming: ExperienceState): Int = synchronized(LOCK) {
        val s = load()
        val next = ExperienceState(incoming.days + s.days, incoming.rulings + s.rulings)
        if (next != s) save(next)
        (next.days.size - s.days.size) + (next.rulings.size - s.rulings.size)
    }
}
