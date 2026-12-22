package org.ecangi.agent.iaaa.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LearningAnalystTest {
    private val today = LocalDate.of(2026, 12, 22)
    private fun ago(n: Int) = today.minusDays(n.toLong())
    private fun days(tool: String, vararg t: Pair<Int, Tally>) =
        t.associate { (n, tally) -> ago(n) to LearningDay(tools = mapOf(tool to tally)) }
    private fun ids(s: ExperienceState, active: Set<String> = emptySet()) =
        LearningAnalyst.suggestions(s, today, active).map { it.id }

    @Test fun nothingIsSuggestedFromNothingOrFromASuccessfulTool() {
        assertTrue(ids(ExperienceState()).isEmpty())
        assertTrue(ids(ExperienceState(days("web_search", 0 to Tally(9), 1 to Tally(9), 2 to Tally(9)))).isEmpty())
    }

    @Test fun oneBadEveningTeachesNothingButTheSamePatternOverThreeDaysDoes() {
        assertTrue(ids(ExperienceState(days("read_web_page", 0 to Tally(1, 11)))).isEmpty())
        val s = ExperienceState(days("read_web_page", 0 to Tally(1, 3), 1 to Tally(0, 4), 5 to Tally(0, 4)))
        val found = LearningAnalyst.suggestions(s, today, emptySet()).single()
        assertEquals(Suggestion("weak:read_web_page", SuggestionKind.WEAK_ROUTE, "read_web_page", 11, 12), found)
    }

    @Test fun aToolThatFailsHalfTheTimeIsNotCondemnedOnFewRuns() {
        assertTrue(ids(ExperienceState(days("x", 0 to Tally(2, 1), 1 to Tally(1, 2), 2 to Tally(1, 1)))).isEmpty())
    }

    @Test fun refusalsCountOnlyWhenRepeatedOnSeparateDaysAndDominant() {
        assertTrue(ids(ExperienceState(days("dial", 0 to Tally(0, 0, 3)))).isEmpty())
        assertTrue(ids(ExperienceState(days("dial", 0 to Tally(3, 0, 2), 1 to Tally(3, 0, 1)))).isEmpty())
        val s = ExperienceState(days("dial", 0 to Tally(0, 0, 2), 1 to Tally(0, 0, 1)))
        assertEquals(listOf("declined:dial"), ids(s))
    }

    @Test fun evidenceOlderThanTheWindowOrDatedInTheFutureIsIgnored() {
        val old = days("dial", 30 to Tally(0, 0, 5), 31 to Tally(0, 0, 5))
        val future = days("dial", -1 to Tally(0, 0, 5), -2 to Tally(0, 0, 5))
        assertTrue(ids(ExperienceState(old)).isEmpty())
        assertTrue(ids(ExperienceState(future)).isEmpty())
        val edge = days("dial", 29 to Tally(0, 0, 2), 28 to Tally(0, 0, 2))
        assertEquals(listOf("declined:dial"), ids(ExperienceState(edge)))
    }

    @Test fun aDecidedSuggestionNeverComesBack() {
        val d = days("dial", 0 to Tally(0, 0, 4), 1 to Tally(0, 0, 4))
        for (r in listOf(Ruling.APPROVED, Ruling.REJECTED)) {
            val decided = ExperienceState(d, mapOf("declined:dial" to OwnerRuling(r, ago(0), "k")))
            assertTrue(ids(decided, setOf("k")).isEmpty())
        }
    }

    private fun evenings(from: Int, to: Int, part: DayPart, n: Int) =
        (from..to).associate { ago(it) to LearningDay(mapOf(part to n)) }

    @Test fun workTimeNeedsManyRequestsOverManyDaysAndAClearMajority() {
        assertTrue(ids(ExperienceState(evenings(0, 5, DayPart.EVENING, 10))).isEmpty())
        assertEquals(listOf("time:evening"), ids(ExperienceState(evenings(0, 7, DayPart.EVENING, 5))))
        val mixed = (0..9).associate { ago(it) to LearningDay(mapOf(DayPart.EVENING to 3, DayPart.MORNING to 3)) }
        assertTrue(ids(ExperienceState(mixed)).isEmpty())
    }

    @Test fun onlyOneWorkTimeRuleIsInForceAndItIsDoubtedWhenHisHabitMoves() {
        val rulings = mapOf("time:evening" to OwnerRuling(Ruling.APPROVED, ago(10), "k"))
        val s = ExperienceState(evenings(0, 9, DayPart.MORNING, 5), rulings)
        assertEquals(listOf("retire:time:evening"), ids(s, setOf("k")))
        // The rule he cancelled himself no longer blocks the new habit.
        assertEquals(listOf("time:morning"), ids(s, emptySet()))
        // After he drops it, the new habit may be suggested.
        val dropped = s.copy(rulings = mapOf("time:evening" to OwnerRuling(Ruling.RETIRED, ago(0))))
        assertEquals(listOf("time:morning"), ids(dropped))
    }

    @Test fun aWithdrawnWorkTimeWithLittleNewEvidenceIsHandledSafely() {
        val d = evenings(5, 14, DayPart.EVENING, 9) + evenings(0, 2, DayPart.MORNING, 1)
        val s = ExperienceState(d, mapOf("time:evening" to OwnerRuling(Ruling.RETIRED, ago(4))))
        assertTrue(ids(s).isEmpty())
    }

    @Test fun anApprovedRuleIsDoubtedOnlyByEvidenceAfterTheApproval() {
        val rulings = mapOf("weak:x" to OwnerRuling(Ruling.APPROVED, ago(5), "k"))
        val before = ExperienceState(days("x", 6 to Tally(20), 5 to Tally(20)), rulings)
        assertTrue(ids(before, setOf("k")).isEmpty())
        val after = ExperienceState(days("x", 4 to Tally(4), 1 to Tally(4)), rulings)
        assertEquals(listOf("retire:weak:x"), ids(after, setOf("k")))
        // Cancelled by him already, or he chose to keep it: silence.
        assertTrue(ids(after, emptySet()).isEmpty())
        val kept = after.copy(rulings = rulings + ("retire:weak:x" to OwnerRuling(Ruling.REJECTED, today)))
        assertTrue(ids(kept, setOf("k")).isEmpty())
    }

    @Test fun aDoNotProposeRuleIsNeverDoubtedByRunsHeAskedFor() {
        val s = ExperienceState(days("dial", 0 to Tally(20), 1 to Tally(20)),
            mapOf("declined:dial" to OwnerRuling(Ruling.APPROVED, ago(5), "k")))
        assertTrue(ids(s, setOf("k")).isEmpty())
    }

    @Test fun afterAWithdrawalOnlyNewFailuresCanBringTheRuleBack() {
        val withdrawn = mapOf("weak:x" to OwnerRuling(Ruling.RETIRED, ago(3)))
        val old = days("x", 10 to Tally(0, 5), 9 to Tally(0, 5), 8 to Tally(0, 5))
        assertTrue(ids(ExperienceState(old, withdrawn)).isEmpty())
        val new = days("x", 2 to Tally(0, 4), 1 to Tally(0, 4), 0 to Tally(0, 4))
        assertEquals(listOf("weak:x"), ids(ExperienceState(old + new, withdrawn)))
    }
}
