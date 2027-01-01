package org.ecangi.agent.iaaa.learning

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CountedIdsTest {
    private val run = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private val other = "7c9e6679-7425-40de-944b-e07fc1f90ae7"

    @Test fun aWholeRunIsOneRangeAndIsNeverForgotten() {
        val all = (1..5_000).fold(CountedIds()) { done, n -> done + listOf("$run#$n") }
        assertEquals(mapOf(run to listOf(1..5_000)), all.runs)
        assertTrue("$run#1" in all && "$run#5000" in all)
        assertFalse("$run#5001" in all || "$other#1" in all)
    }

    @Test fun gapsStayOpenUntilTheyAreFilledInAnyOrder() {
        val some = CountedIds() + listOf("$run#5", "$run#1", "$run#2", "older-name")
        assertEquals(listOf(1..2, 5..5), some.runs[run])
        assertTrue("older-name" in some)
        assertFalse("$run#3" in some)
        assertEquals(listOf(1..5), (some + listOf("$run#4", "$run#3")).runs[run])
    }

    @Test fun joiningKnowsWhatEitherSideCountedAndIsTheSameTwice() {
        val here = CountedIds() + listOf("$run#1", "$run#2")
        val there = CountedIds() + listOf("$run#2", "$run#3", "$other#1", "x")
        val both = here.join(there)
        assertEquals(mapOf(run to listOf(1..3), other to listOf(1..1)), both.runs)
        assertEquals(both, both.join(there))
        assertEquals(both, there.join(here))
    }

    private val day = LocalDate.of(2026, 12, 24)
    private fun worked(id: String) = Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED), id)

    /** AL-01-R3: the names and what they said are joined together, so the count is the number of names. */
    @Test fun whatTheyJoinIsWhatIsCounted() {
        val here = CountedIds().counting(listOf(worked("$run#1"), worked("$run#2")))
        val there = CountedIds().counting(listOf(worked("$run#2"), worked("$other#1"), worked("x")))
        val both = here.join(there)
        assertEquals(mapOf(day to LearningDay(mapOf(DayPart.NIGHT to 4), mapOf("dial" to Tally(4)))), both.days())
        assertEquals(both, both.join(there))
        assertEquals(both, there.join(here))
        assertEquals(both, both.join(here).join(both))
        assertEquals(4, both.size)
    }

    @Test fun twoRecordsThatContradictEachOtherAreRefusedNotGuessed() {
        val said = CountedIds().counting(listOf(worked("$run#1")))
        val otherwise = CountedIds().counting(listOf(worked("$run#1").copy(part = DayPart.MORNING)))
        assertTrue(runCatching { said.join(otherwise) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(said.consistent())
        assertFalse("says something about one never counted", CountedIds(what = said.what).consistent())
    }

    @Test fun newNamesNeverRepeatAndAreRememberedAsNumbers() {
        val names = List(100) { CountedIds.next() }
        assertEquals(100, names.toSet().size)
        assertEquals(1, (CountedIds() + names).runs.size)
        assertTrue((CountedIds() + names).others.isEmpty())
    }

    @Test fun itIsSavedStrictlyAndAnOlderListIsStillRead() {
        val s = ExperienceState(counted = CountedIds() + listOf("$run#1", "$run#3", "older-name"))
        val saved = ExperienceCodec.encode(s)
        assertEquals(s, ExperienceCodec.decode(JSONObject(saved.toString())))
        val old = JSONObject(saved.toString()).apply { remove("counted_runs") }
        assertEquals(setOf("older-name"), ExperienceCodec.decode(old).counted.others)
        for (bad in listOf("""{"x":[1,2]}""", """{"$run":[1]}""", """{"$run":[]}""", """{"$run":[3,1]}""",
            """{"$run":[0,1]}""", """{"$run":["1",2]}""", "[]"))
            assertTrue(bad, runCatching {
                ExperienceCodec.decode(JSONObject(saved.toString()).put("counted_runs",
                    if (bad == "[]") org.json.JSONArray() else JSONObject(bad)))
            }.isFailure)
    }
}
