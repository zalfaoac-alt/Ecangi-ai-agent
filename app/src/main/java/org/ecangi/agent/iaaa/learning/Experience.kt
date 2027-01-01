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

    operator fun minus(o: Tally) = Tally(worked - o.worked, failed - o.failed, declined - o.declined)
    fun within(o: Tally?) = o != null && worked <= o.worked && failed <= o.failed && declined <= o.declined

    fun with(outcome: Outcome, times: Int = 1) = when (outcome) {
        Outcome.WORKED -> copy(worked = worked + times)
        Outcome.FAILED -> copy(failed = failed + times)
        Outcome.DECLINED -> copy(declined = declined + times)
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

    operator fun plus(o: LearningDay) = LearningDay(
        (parts.keys + o.parts.keys).associateWith { (parts[it] ?: 0) + (o.parts[it] ?: 0) },
        (tools.keys + o.tools.keys).associateWith { (tools[it] ?: Tally()) + (o.tools[it] ?: Tally()) })

    fun plus(part: DayPart, outcomes: Map<String, Outcome>) = this + of(part, outcomes)

    /** What is left without [o]; null when [o] is not part of this day. */
    fun without(o: LearningDay): LearningDay? {
        val fits = o.parts.all { (p, n) -> n <= (parts[p] ?: 0) } && o.tools.all { (t, n) -> n.within(tools[t]) }
        return if (!fits) null else LearningDay(
            parts.mapValues { (p, n) -> n - (o.parts[p] ?: 0) }.filter { (p, n) -> n > 0 || p !in o.parts },
            tools.mapValues { (t, n) -> n - (o.tools[t] ?: Tally()) }
                .filter { (t, n) -> n != Tally() || t !in o.tools })
    }

    companion object {
        /** [times] requests in [part], each with the same [outcomes]. */
        fun of(part: DayPart, outcomes: Map<String, Outcome>, times: Int = 1) =
            LearningDay(mapOf(part to times), outcomes.mapValues { (_, o) -> Tally().with(o, times) })
    }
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
        val all = fresh.map { it.said() }.fold(days) { sum, o ->
            sum + (o.day to (sum[o.day] ?: LearningDay()).plus(o.part, o.outcomes))
        }
        return copy(days = all, counted = counted.counting(fresh))
    }

    /** The part of [days] whose observations are not known one by one (from before AL-01-R3). */
    fun unnamed(): Map<LocalDate, LearningDay> = counted.days().let { known ->
        days.mapValues { (day, d) -> known[day]?.let { d.without(it) ?: LearningDay() } ?: d }
    }

    /**
     * Pure: everything either side counted, once. Known observations are joined name by name and counted from that, so
     * two phones that learned on the same day add up and the same copy joined again changes nothing. Only counts
     * without names keep the higher of the two. Rulings here win.
     */
    fun join(o: ExperienceState): ExperienceState {
        val both = counted.join(o.counted)
        val known = both.days()
        val here = unnamed()
        val there = o.unnamed()
        val all = (days.keys + o.days.keys + known.keys).associateWith {
            (here[it] ?: LearningDay()).join(there[it] ?: LearningDay()) + (known[it] ?: LearningDay())
        }
        return ExperienceState(all, o.rulings + rulings, both)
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
