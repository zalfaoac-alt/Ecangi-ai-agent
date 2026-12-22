package org.ecangi.agent.iaaa.orchestra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverageTest {
    @Test fun aBreakOffMarksOnlyTheStepsNotFinished() {
        val c = Coverage(2)
        c.set(0, "a", Coverage.SEARCHED); c.setMissing("a", "NETWORK")
        assertTrue(c.complete(0)); assertFalse(c.complete(1)); assertTrue(c.failed(1) && c.anyFailed())
        assertEquals(mapOf("a" to "NETWORK"), c.summary())
    }

    @Test fun aGapByChoiceIsIncompleteButNotAFailure() {
        val c = Coverage(1); c.setAll("a", Coverage.OFF)
        assertFalse(c.complete(0)); assertFalse(c.anyFailed())
        c.setAll("a", Coverage.NO_CATALOG); assertTrue(c.anyFailed())
    }
}
