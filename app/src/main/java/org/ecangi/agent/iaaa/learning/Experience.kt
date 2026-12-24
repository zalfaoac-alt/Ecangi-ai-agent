package org.ecangi.agent.iaaa.learning

import java.time.LocalDate

/**
 * Advanced Learning (owner's order, Dec 22 2026): Eagle learns from its own experience, not only from corrections.
 * What is kept is counts only: per day, how each tool ended (worked, failed, declined by the owner) and in which part
 * of the day he worked. No question, answer, name, address or page text is ever stored here.
 */
enum class DayPart {
    MORNING, AFTERNOON, EVENING, NIGHT;

    companion object {
        private val morning = 5..11
        private val afternoon = 12..16
        private val evening = 17..21

        /** Pure: the same parts of the day that Situation tells the model. */
        fun of(hour: Int): DayPart = when (hour) {
            in morning -> MORNING
            in afternoon -> AFTERNOON
            in evening -> EVENING
            else -> NIGHT
        }
    }
}

enum class Outcome { WORKED, FAILED, DECLINED }

/** How often one tool ended each way; one request counts a tool once, however many times it was called. */
data class Tally(val worked: Int = 0, val failed: Int = 0, val declined: Int = 0) {
    val runs get() = worked + failed
    val asked get() = runs + declined

    operator fun plus(o: Tally) = Tally(worked + o.worked, failed + o.failed, declined + o.declined)

    fun join(o: Tally) = Tally(maxOf(worked, o.worked), maxOf(failed, o.failed), maxOf(declined, o.declined))

    fun with(outcome: Outcome) = when (outcome) {
        Outcome.WORKED -> copy(worked = worked + 1)
        Outcome.FAILED -> copy(failed = failed + 1)
        Outcome.DECLINED -> copy(declined = declined + 1)
    }
}

data class LearningDay(val parts: Map<DayPart, Int> = emptyMap(), val tools: Map<String, Tally> = emptyMap()) {
    /** The part that held most of the day's requests; null for a tie or an empty day. One day is one vote. */
    fun mainPart(): DayPart? {
        val most = parts.values.maxOrNull() ?: return null
        return parts.filterValues { it == most }.keys.singleOrNull()
    }

    /** The higher of each count: the same records joined twice stay the same. */
    fun join(o: LearningDay) = LearningDay(
        (parts.keys + o.parts.keys).associateWith { maxOf(parts[it] ?: 0, o.parts[it] ?: 0) },
        (tools.keys + o.tools.keys).associateWith { (tools[it] ?: Tally()).join(o.tools[it] ?: Tally()) })

    fun plus(part: DayPart, outcomes: Map<String, Outcome>) = LearningDay(
        parts + (part to (parts[part] ?: 0) + 1),
        tools + outcomes.map { (tool, o) -> tool to (tools[tool] ?: Tally()).with(o) })
}

/**
 * RETIRED = a rule he approved, later withdrawn because newer evidence no longer supports it. APPROVING and RETIRING
 * (audit AL-01, AL-02) = he has tapped and the rule in memory is being written or removed; if the app dies in between,
 * the next look at the screen finishes what he ordered.
 */
enum class Ruling { APPROVED, REJECTED, RETIRED, APPROVING, RETIRING }

/** The owner's decision on one suggestion; [lesson] is the memory key of the rule his approval created. */
data class OwnerRuling(val ruling: Ruling, val day: LocalDate, val lesson: String = "")

data class ExperienceState(val days: Map<LocalDate, LearningDay> = emptyMap(),
                           val rulings: Map<String, OwnerRuling> = emptyMap(),
                           val counted: CountedIds = CountedIds()) {
    /** Pure: this state with each of [observations] counted, unless it already was. */
    fun with(observations: List<Observation>): ExperienceState {
        val fresh = observations.distinctBy { it.id }.filterNot { it.id in counted }
        val all = fresh.fold(days) { sum, o ->
            val outcomes = o.outcomes.filterKeys(ExperienceStore::validTool)
            sum + (o.day to (sum[o.day] ?: LearningDay()).plus(o.part, outcomes))
        }
        return copy(days = all, counted = counted + fresh.map { it.id })
    }
}

/** Names of suggestions: what kind, then the tool or part of the day. */
object LearningIds {
    private const val RETIRE_PREFIX = "retire:"

    fun weakId(tool: String) = "weak:$tool"
    fun declinedId(tool: String) = "declined:$tool"
    fun workId(part: DayPart) = "time:${part.name.lowercase()}"
    fun retireId(id: String) = RETIRE_PREFIX + id
    fun kind(id: String): SuggestionKind? = when (id.substringBefore(':')) {
        "weak" -> SuggestionKind.WEAK_ROUTE
        "declined" -> SuggestionKind.DECLINED
        "time" -> SuggestionKind.WORK_TIME
        "retire" -> SuggestionKind.RETIRE
        else -> null
    }
    /** The approved suggestion a retirement is about, or null when [id] is not a retirement. */
    fun retired(id: String): String? = id.takeIf { it.startsWith(RETIRE_PREFIX) }?.removePrefix(RETIRE_PREFIX)
}
