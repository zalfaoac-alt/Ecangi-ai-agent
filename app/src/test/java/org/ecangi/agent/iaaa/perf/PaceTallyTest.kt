package org.ecangi.agent.iaaa.perf

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.concurrent.thread

class PaceTallyTest {
    private val tally = PaceTally()

    @Test fun `frames and touches are sorted by how long they took`() {
        listOf(8L, 49L, 50L, 699L, 700L, 2_000L).forEach(tally::frame)
        listOf(-3L, 100L, 101L, 900L).forEach(tally::touched)
        val day = tally.take()
        assertEquals(listOf(6L, 2L, 2L), listOf(day.frames, day.slow, day.frozen))
        assertEquals(listOf(4L, 2L, 900L), listOf(day.touches, day.late, day.worstTouch))
    }

    @Test fun `starts freezes and shortages are counted`() {
        tally.started(StartupClock.Start(true, 1_200)); tally.started(StartupClock.Start(false, 200))
        tally.froze(Freeze(800, listOf("a"))); tally.froze(Freeze(1_900, listOf("b"))); tally.shortage()
        assertEquals(PaceDay(cold = listOf(1_200), warm = listOf(200), freezes = 2, worst = Freeze(1_900, listOf("b")),
            lowMemory = 1), tally.take())
        assertEquals("taken once", PaceDay(), tally.take())
    }

    @Test fun `what could not be written is counted again with the next`() {
        tally.frame(10)
        val lost = tally.take()
        tally.frame(10)
        tally.back(lost)
        assertEquals(2, tally.take().frames)
    }

    @Test fun `counting from several threads loses nothing`() {
        List(4) { thread { repeat(500) { tally.frame(10); tally.touched(10) } } }.forEach { it.join() }
        tally.take().let { assertEquals(listOf(2_000L, 2_000L), listOf(it.frames, it.touches)) }
    }
}
