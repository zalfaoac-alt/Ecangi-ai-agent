package org.ecangi.agent.iaaa.orchestra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolExperienceTest {
    private var now = OrchestraFixtures.NOW
    private val file = OrchestraFixtures.file()
    private val seen = ToolExperience(file) { now }
    private val hour = 3_600_000L

    @Test fun countsSurviveARestartAndHoldNoContent() {
        seen.record("composio:A", true, 400); seen.record("composio:A", false, 600)
        val again = ToolExperience(file) { now }.of("composio:A")!!
        assertEquals(1, again.good); assertEquals(1, again.bad); assertEquals(500, again.millis)
        assertEquals(setOf("good", "bad", "row", "at", "ms"),
            org.json.JSONObject(file.readText()).getJSONObject("composio:A").keySet())
    }

    @Test fun neverUsedSitsInTheMiddle() {
        assertEquals(0.5, seen.reliability("x"), 0.0)
        seen.record("good", true, null); seen.record("bad", false, null)
        assertTrue(seen.reliability("good") > 0.5 && seen.reliability("bad") < 0.5)
    }

    @Test fun threeFailuresInARowRestTheToolForAnHourOnly() {
        repeat(2) { seen.record("t", false, null) }
        assertFalse(seen.resting("t"))
        seen.record("t", false, null); assertTrue(seen.resting("t"))
        now += hour; assertFalse(seen.resting("t"))
        seen.record("t", false, null); assertTrue(seen.resting("t"))
        seen.record("t", true, null); assertFalse(seen.resting("t"))
    }

    @Test fun oldExperienceFadesAndExpires() {
        repeat(40) { seen.record("t", false, null) }
        repeat(30) { seen.record("t", true, null) }
        assertTrue("a repaired tool recovers", seen.reliability("t") > 0.5)
        now += 91 * 24 * hour; assertNull(seen.of("t"))
        now -= 200 * 24 * hour; assertNull("a clock set back proves nothing", seen.of("t"))
    }

    @Test fun waitingForTheOwnerIsNotTheToolsSpeed() {
        seen.record("t", true, 200); seen.record("t", true, 45_000)
        assertEquals(200, seen.of("t")!!.millis)
    }

    @Test fun theListIsBoundedAndADamagedFileStartsAfresh() {
        (0..ToolExperience.MAX_ROWS).forEach { seen.record("k$it", true, 1) }
        assertNull(seen.of("k0")); assertNotNull(seen.of("k${ToolExperience.MAX_ROWS}"))
        val broken = OrchestraFixtures.file().also { it.writeText("{oops") }
        val fresh = ToolExperience(broken) { now }
        assertNull(fresh.of("a")); fresh.record("a", true, 1); assertEquals(1, fresh.of("a")!!.good)
    }
}
