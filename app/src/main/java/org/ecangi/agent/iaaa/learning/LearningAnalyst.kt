package org.ecangi.agent.iaaa.learning

import java.time.LocalDate

enum class SuggestionKind { DECLINED, WEAK_ROUTE, WORK_TIME, RETIRE }

/**
 * One thing Eagle thinks it learned, with the counts behind it. [count] of [total] is the evidence shown to the owner.
 * It changes nothing until he approves it.
 */
data class Suggestion(val id: String, val kind: SuggestionKind, val subject: String, val count: Int, val total: Int)

/**
 * Pure and deterministic: no model call, no cost, nothing leaves the phone. A pattern is suggested only when even the
 * cautious end of a 99% interval supports it, over several separate days, so one bad evening teaches nothing. 99%, not
 * 95%, because the question is asked again every day: LearningSimulationTest measures the false alarms over a year.
 */
object LearningAnalyst {
    const val WINDOW_DAYS = 30L
    const val MIN_RUNS = 10
    const val MIN_DECLINED = 5
    const val MIN_WORK_DAYS = 10
    private const val MIN_TOOL_DAYS = 3
    private const val MIN_DECLINED_DAYS = 3
    private const val DECLINED_FLOOR = 0.4
    private const val WEAK_CEILING = 0.6
    private const val RECOVERED_FLOOR = 0.6
    private const val WORK_FLOOR = 0.5

    /** What to show him now, newest evidence only. [activeLessons] are the memory keys still in force. */
    fun suggestions(state: ExperienceState, today: LocalDate, activeLessons: Set<String>): List<Suggestion> {
        val tools = state.days.values.flatMapTo(sortedSetOf()) { it.tools.keys }
        val found = tools.mapNotNull { declined(state, it, today) } + tools.mapNotNull { weak(state, it, today) } +
            listOfNotNull(workTime(state, today, activeLessons)) + retirements(state, today, activeLessons)
        return found.sortedWith(compareBy<Suggestion> { it.kind }.thenByDescending { it.count }.thenBy { it.id })
    }

    /** Days that count for [id]: inside the window, and after a rule on the same subject was withdrawn. */
    private fun window(state: ExperienceState, id: String, today: LocalDate): List<LearningDay>? {
        val ruling = state.rulings[id]
        if (ruling != null && ruling.ruling != Ruling.RETIRED) return null
        val from = today.minusDays(WINDOW_DAYS - 1)
        return state.days.filterKeys { it in from..today && (ruling == null || it > ruling.day) }.values.toList()
    }

    private fun tally(days: Collection<LearningDay>, tool: String): Tally =
        days.fold(Tally()) { sum, day -> sum + (day.tools[tool] ?: Tally()) }

    private fun declined(state: ExperienceState, tool: String, today: LocalDate): Suggestion? {
        val id = LearningIds.declinedId(tool)
        val days = window(state, id, today) ?: return null
        val t = tally(days, tool)
        val separate = days.count { (it.tools[tool]?.declined ?: 0) > 0 }
        val clear = t.declined >= MIN_DECLINED && separate >= MIN_DECLINED_DAYS &&
            LearningStats.interval(t.declined, t.asked).start >= DECLINED_FLOOR
        return if (clear) Suggestion(id, SuggestionKind.DECLINED, tool, t.declined, t.asked) else null
    }

    private fun weak(state: ExperienceState, tool: String, today: LocalDate): Suggestion? {
        val id = LearningIds.weakId(tool)
        val days = window(state, id, today) ?: return null
        val t = tally(days, tool)
        val separate = days.count { (it.tools[tool]?.failed ?: 0) > 0 }
        val clear = t.runs >= MIN_RUNS && separate >= MIN_TOOL_DAYS &&
            LearningStats.interval(t.worked, t.runs).endInclusive < WEAK_CEILING
        return if (clear) Suggestion(id, SuggestionKind.WEAK_ROUTE, tool, t.failed, t.runs) else null
    }

    private fun workTime(state: ExperienceState, today: LocalDate, active: Set<String>): Suggestion? {
        val part = topPart(state, today)
        val id = LearningIds.workId(part)
        val days = window(state, id, today) ?: return null
        // A day is one vote, however busy: thirty messages on one evening are not a habit.
        val worked = days.filter { it.parts.isNotEmpty() }
        val own = worked.count { it.mainPart() == part }
        // One work-time rule at a time: a second one waits until the first is no longer in force.
        val taken = state.rulings.any { (key, r) ->
            key.startsWith("time:") && r.ruling == Ruling.APPROVED && r.lesson in active }
        val clear = !taken && worked.size >= MIN_WORK_DAYS &&
            LearningStats.interval(own, worked.size).start >= WORK_FLOOR
        return if (clear) Suggestion(id, SuggestionKind.WORK_TIME, part.name, own, worked.size) else null
    }

    private fun topPart(state: ExperienceState, today: LocalDate): DayPart {
        val from = today.minusDays(WINDOW_DAYS - 1)
        val days = state.days.filterKeys { it in from..today }.values
        return DayPart.entries.maxBy { p -> days.count { it.mainPart() == p } }
    }

    /**
     * An approved rule is not for ever: when the evidence gathered after his approval contradicts it, Eagle suggests
     * dropping it. Only rules still in force are looked at; one he cancelled himself stays cancelled. A "do not
     * propose" rule is never doubted: afterwards the tool runs only when he asks, so its success proves nothing.
     */
    private fun retirements(state: ExperienceState, today: LocalDate, active: Set<String>): List<Suggestion> =
        state.rulings.filter { (id, r) -> r.ruling == Ruling.APPROVED && r.lesson in active &&
            // He has not already refused to drop this rule.
            state.rulings[LearningIds.retireId(id)]?.ruling != Ruling.REJECTED }
            .mapNotNull { (id, r) ->
                val from = maxOf(today.minusDays(WINDOW_DAYS - 1), r.day.plusDays(1))
                val days = state.days.filterKeys { it in from..today }.values
                contradicted(id, days)
            }

    private fun contradicted(id: String, days: Collection<LearningDay>): Suggestion? {
        val subject = id.substringAfter(':')
        val t = tally(days, subject)
        return when (id.substringBefore(':')) {
            "weak" -> retire(id, subject, t.worked, t.runs)
            "time" -> {
                val worked = days.filter { it.parts.isNotEmpty() }
                val total = worked.size
                val own = worked.count { it.mainPart()?.name.equals(subject, true) }
                val moved = total >= MIN_WORK_DAYS && LearningStats.interval(own, total).endInclusive < WORK_FLOOR
                if (!moved) null
                else Suggestion(LearningIds.retireId(id), SuggestionKind.RETIRE, subject, total - own, total)
            }
            else -> null
        }
    }

    private fun retire(id: String, subject: String, good: Int, total: Int): Suggestion? =
        if (total >= MIN_RUNS && LearningStats.interval(good, total).start > RECOVERED_FLOOR)
            Suggestion(LearningIds.retireId(id), SuggestionKind.RETIRE, subject, good, total) else null
}
