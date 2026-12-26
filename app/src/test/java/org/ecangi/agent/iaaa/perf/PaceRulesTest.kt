package org.ecangi.agent.iaaa.perf

import org.ecangi.agent.iaaa.diag.Incident
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PaceRulesTest {
    private val today = LocalDate.of(2026, 12, 26)
    private fun rules(vararg days: Pair<Long, PaceDay>) =
        PaceRules.incidents(days.associate { today.minusDays(it.first) to it.second }, today)
    private fun ids(vararg days: Pair<Long, PaceDay>) = rules(*days).map { it.rule }

    @Test fun `a fast phone with little use has nothing to report`() {
        val good = PaceDay(cold = List(5) { 900 }, frames = 2_000, slow = 10, touches = 200, late = 1, worstTouch = 120,
            freezes = 1, worst = Freeze(750, listOf("a")), use = PhoneUse(60_000, 60_000, 20, 1_000_000, 1_000_000))
        assertEquals(emptyList<String>(), ids(0L to good, 1L to good, 5L to good, 6L to good, 7L to good))
        assertEquals(emptyList<String>(), ids())
    }

    @Test fun `slow opening needs three starts and most of them slow`() {
        assertEquals(emptyList<String>(), ids(0L to PaceDay(cold = listOf(9_000, 9_000))))
        assertEquals(emptyList<String>(), ids(0L to PaceDay(cold = listOf(9_000, 900, 900))))
        assertEquals(listOf("slow-start"), ids(0L to PaceDay(cold = listOf(9_000, 6_000)), 1L to PaceDay(cold = listOf(900, 7_000))))
        assertEquals("old days do not count", emptyList<String>(), ids(3L to PaceDay(cold = List(5) { 9_000 })))
    }

    @Test fun `a freeze as long as Android's no answer window is reported with its place`() {
        val found = rules(0L to PaceDay(freezes = 1, worst = Freeze(5_000, listOf("ChatStore.readAll:40")))).single()
        assertEquals("ui-freeze", found.rule)
        assertEquals(Incident.Severity.P2, found.severity)
        assertEquals(listOf("at ChatStore.readAll:40"), found.evidence)
        assertEquals(Incident.Cause.PROBABLE, found.cause)
        val unknown = rules(0L to PaceDay(freezes = 5, worst = Freeze(800, emptyList()))).single()
        assertEquals(Incident.Severity.P3 to Incident.Cause.UNKNOWN, unknown.severity to unknown.cause)
        assertEquals(emptyList<String>(), ids(0L to PaceDay(freezes = 4, worst = Freeze(800, emptyList()))))
    }

    @Test fun `late touches need enough touches`() {
        assertEquals(emptyList<String>(), ids(0L to PaceDay(touches = 49, late = 49)))
        assertEquals(emptyList<String>(), ids(0L to PaceDay(touches = 100, late = 10)))
        assertEquals(listOf("late-touch"), ids(0L to PaceDay(touches = 100, late = 11)))
    }

    @Test fun `heavy use of one day is reported and two moderate days are not added together`() {
        val two = PhoneUse(awakeMs = 4_000_000, received = 150L * 1024 * 1024)
        assertEquals(emptyList<String>(), ids(0L to PaceDay(use = two), 1L to PaceDay(use = two)))
        assertEquals(listOf("background-use"), ids(0L to PaceDay(use = PhoneUse(awakeMs = 7_200_001))))
        assertEquals(listOf("background-use"), ids(0L to PaceDay(use = PhoneUse(sent = 200L * 1024 * 1024 + 1))))
    }

    @Test fun `repeated memory shortage is reported`() {
        assertEquals(emptyList<String>(), ids(0L to PaceDay(lowMemory = 2)))
        assertEquals(listOf("low-memory"), ids(0L to PaceDay(lowMemory = 2), 2L to PaceDay(lowMemory = 1)))
    }

    @Test fun `opening that became slower than before is found although it is under the limit`() {
        val found = rules(0L to PaceDay(cold = List(5) { 2_100 }), 6L to PaceDay(cold = List(5) { 1_000 })).single()
        assertEquals("slower-than-before", found.rule)
        assertTrue(found.observed, "2100" in found.observed)
        assertTrue(found.expected, "1000" in found.expected)
    }

    @Test fun `a small change, few measurements or a faster phone are no regression`() {
        val before = 6L to PaceDay(cold = List(5) { 1_000 })
        assertEquals(emptyList<String>(), ids(0L to PaceDay(cold = List(5) { 1_400 }), before))
        assertEquals(emptyList<String>(), ids(0L to PaceDay(cold = List(4) { 3_000 }), before))
        assertEquals(emptyList<String>(), ids(0L to PaceDay(cold = List(5) { 500 }), before))
        assertEquals("under the noise", emptyList<String>(),
            ids(0L to PaceDay(cold = List(5) { 390 }), 6L to PaceDay(cold = List(5) { 200 })))
    }

    @Test fun `each measure that worsened is its own finding`() {
        val found = rules(0L to PaceDay(frames = 1_000, slow = 200, touches = 100, late = 9),
            5L to PaceDay(frames = 1_000, slow = 20, touches = 100, late = 1))
        assertEquals(2, found.size)
        assertEquals(2, found.map { it.fingerprint }.toSet().size)
    }

    @Test fun `every rule has its name in the list that rechecks use`() {
        val all = rules(0L to PaceDay(cold = List(5) { 9_000 }, touches = 100, late = 90, freezes = 9, worst = Freeze(6_000, emptyList()),
            lowMemory = 5, use = PhoneUse(awakeMs = 9_000_000)), 6L to PaceDay(cold = List(5) { 1_000 }, touches = 100))
        assertEquals(PaceRules.IDS, all.map { it.rule }.toSet())
    }
}
