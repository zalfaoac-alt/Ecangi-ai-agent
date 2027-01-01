package org.ecangi.agent.iaaa.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaceDayTest {
    private val full = PaceDay(listOf(900, 1_200), listOf(300), 1_000, 20, 2, 60, 3, 240, 2,
        Freeze(1_500, listOf("ChatScreen.draw:12")), 1, PhoneUse(5_000, 60_000, 4, 10, 20))

    @Test fun `a day is read back as it was written`() = assertEquals(full, PaceDay.of(full.json()))

    @Test fun `an empty day is read back empty`() {
        assertEquals(PaceDay(), PaceDay.of(PaceDay().json()))
        assertNull(PaceDay.of(PaceDay().json()).worst)
    }

    @Test fun `two parts of a day add up and the worst moment is kept`() {
        val sum = full + PaceDay(cold = listOf(700), touches = 1, worstTouch = 10, freezes = 1,
            worst = Freeze(800, emptyList()))
        assertEquals(listOf(900L, 1_200L, 700L), sum.cold)
        assertEquals(61, sum.touches)
        assertEquals(240, sum.worstTouch)
        assertEquals(3, sum.freezes)
        assertEquals(1_500, sum.worst!!.ms)
    }

    @Test fun `only the last starts of a day are kept`() {
        val many = (1L..50L).fold(PaceDay()) { day, ms -> day + PaceDay(cold = listOf(ms)) }
        assertEquals(PaceDay.STARTS, many.cold.size)
        assertEquals(50L, many.cold.last())
    }

    @Test fun `what Android counts again from zero is new use and never less than nothing`() {
        val before = PhoneUse(cpuMs = 100, awakeMs = 500, jobs = 9, received = 1_000, sent = 50)
        val now = PhoneUse(cpuMs = 130, awakeMs = 40, jobs = 9, received = 10, sent = 70)
        assertEquals(PhoneUse(cpuMs = 30, awakeMs = 40, jobs = 0, received = 10, sent = 20), now.since(before))
    }
}
