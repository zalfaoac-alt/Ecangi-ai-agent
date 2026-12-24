package org.ecangi.agent.iaaa.learning

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CountedIdsCodecTest {
    private val run = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private val day = LocalDate.of(2026, 12, 24)
    private fun seen(id: String, outcome: Outcome = Outcome.WORKED) =
        Observation(day, DayPart.NIGHT, mapOf("dial" to outcome, "a_tool" to Outcome.FAILED), id)
    private fun written(c: CountedIds) = JSONObject(JSONObject().also { CountedIdsCodec.encode(c, it) }.toString())
    private val all = CountedIds().counting(
        listOf(seen("$run#1"), seen("$run#2", Outcome.DECLINED), seen("$run#3"), seen("a"), seen("b")))

    @Test fun whatEachOneSaidReadsBackTheSame() {
        assertEquals(all, CountedIdsCodec.decode(written(all)))
        val before = written(all).apply { remove("said") }
        assertEquals("an older record has names only", all.copy(what = emptyMap()), CountedIdsCodec.decode(before))
    }

    @Test fun theDigestDependsOnNamesAndContentAndNotOnTheOrder() {
        val other = CountedIds().counting(
            listOf(seen("b"), seen("$run#3"), seen("a"), seen("$run#2", Outcome.DECLINED), seen("$run#1")))
        assertEquals(all, other)
        assertEquals(CountedIdsCodec.digest(all), CountedIdsCodec.digest(other))
        assertNotEquals(CountedIdsCodec.digest(all), CountedIdsCodec.digest(all.copy(what = emptyMap())))
        assertNotEquals(CountedIdsCodec.digest(all), CountedIdsCodec.digest(all.counting(listOf(seen("$run#4")))))
        assertEquals("", CountedIdsCodec.digest(CountedIds()))
    }

    @Test fun aRowThatDoesNotFitIsRefused() {
        fun row(vararg v: Any) = JSONArray(v.toList())
        val outcomes = row("dial", "WORKED")
        fun refused(name: String, rows: JSONArray) = assertTrue("$name $rows", runCatching {
            CountedIdsCodec.decode(written(all).put("said", JSONObject().put(name, rows)))
        }.exceptionOrNull() is IllegalArgumentException)
        val good = row("$day", "NIGHT", outcomes, row(1, 1))
        assertEquals(1, CountedIdsCodec.decode(written(all).put("said", JSONObject().put(run, row(good)))).what.size)
        refused(run, row(row("$day", "NIGHT", outcomes)))
        refused("not-a-run", row(good))
        refused(run, row(row("$day", "NIGHT", outcomes, row(9, 9))))
        refused(run, row(good, row("$day", "MORNING", outcomes, row(1, 1))))
        refused(run, row(row("$day", "NIGHT", row("dial"), row(1, 1))))
        refused(run, row(row("$day", "NIGHT", row("call Sami", "WORKED"), row(1, 1))))
        refused("", row(row("$day", "NIGHT", outcomes, row(7))))
    }

    /** A total that does not hold what its own observations say is refused before anything is written. */
    @Test fun countsThatDisagreeWithTheirObservationsAreRefused() {
        val s = ExperienceState().with(listOf(seen("$run#1"), seen("$run#2")))
        val saved = ExperienceCodec.encode(s)
        assertEquals(s, ExperienceCodec.decode(JSONObject(saved.toString())))
        assertTrue(runCatching { ExperienceCodec.decode(JSONObject(saved.toString()).put("days", JSONObject())) }
            .exceptionOrNull() is IllegalArgumentException)
    }

    /** Nothing is ever dropped, so the size is measured: a year of heavy use, the app restarted twice a day. */
    @Test fun aYearOfHeavyUseStaysSmall() {
        val tools = List(12) { "tool_$it" }
        val days = List(365) { day.minusDays(it.toLong()) }
        val year = days.flatMapIndexed { d, date ->
            val runs = List(2) { java.util.UUID(d.toLong(), it.toLong()).toString() }
            List(50) { n ->
                Observation(date, DayPart.entries[n % 4], mapOf(tools[(n * 7 + d) % tools.size] to Outcome.WORKED),
                    "${runs[n % 2]}#${n / 2 + 1}")
            }
        }
        val s = ExperienceState().with(year)
        val text = ExperienceCodec.encode(s).toString()
        println("AL-01-R3 one year, ${year.size} observations: ${text.length} bytes")
        assertTrue("${text.length}", text.length < 3 * 1024 * 1024)
        val began = System.nanoTime()
        assertEquals(s, ExperienceCodec.decode(JSONObject(text)))
        println("AL-01-R3 one year decoded in ${(System.nanoTime() - began) / 1_000_000} ms")
    }
}
