package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.perf.Freeze
import org.ecangi.agent.iaaa.perf.PaceDay
import org.ecangi.agent.iaaa.perf.PhoneRoom
import org.ecangi.agent.iaaa.perf.PhoneUse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FindingsTest {
    @Test fun `a full phone is found and its end is proven by a new measurement`() {
        val full = Findings.room(PhoneRoom.LOW - 1)
        assertEquals(Findings.ROOM_RULE, full.incidents.single().rule)
        val free = Findings.room(PhoneRoom.LOW)
        assertEquals(emptyList<Incident>(), free.incidents)
        assertEquals(full.incidents.map { it.fingerprint }.toSet(), free.proven)
    }

    @Test fun `a check that breaks is reported and the others still count`() {
        val all = listOf(Findings.part { error("secret text") },
            Findings.part { Findings.room(1) }).reduce(Findings::plus)
        assertEquals(listOf("check-failed", Findings.ROOM_RULE), all.incidents.map { it.rule })
        assertTrue("secret text" !in all.incidents.toString())
    }

    @Test fun `what was not measured is not shown as zero`() {
        val none = Findings.lines(PaceDay())
        assertEquals(3, none.count { it.endsWith("not measured") })
        val some = Findings.lines(PaceDay(cold = listOf(900, 1_100, 1_000), frames = 200, slow = 4, touches = 50,
            freezes = 1,
            worst = Freeze(800, emptyList()), use = PhoneUse(cpuMs = 61_000, received = 2_048)))
        assertTrue("$some", "half within 1000 ms (3 starts)" in some[0] && "2% of 200" in some[1] &&
            "the longest 800 ms" in some[3])
        assertTrue("$some", "processor 61 s" in some[4] && "received 2 KB" in some[4])
    }
}
