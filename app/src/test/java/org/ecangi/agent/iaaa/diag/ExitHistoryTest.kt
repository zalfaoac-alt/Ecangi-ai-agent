package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 5A faults 13, 22: Android's record of why the process ended — faults vs normal stops. */
class ExitHistoryTest {
    private fun e(reason: Int, time: Long) = ExitHistory.Exit(reason, 0, time, "sk-abcdefghijklmnopqrstuvwx", 1234)

    @Test fun crashesAndAnrsAreFaults_hisStopIsNot() {
        assertTrue(ExitHistory.meaning(4).fault); assertTrue(ExitHistory.meaning(6).fault);
            assertTrue(ExitHistory.meaning(3).fault)
        assertFalse(ExitHistory.meaning(10).fault); assertFalse(ExitHistory.meaning(11).fault);
            assertFalse(ExitHistory.meaning(16).fault)
        assertFalse(ExitHistory.meaning(999).fault)
    }

    @Test fun onlyNewFaultsOldestFirst() {
        val out = ExitHistory.newFaults(listOf(e(6, 30), e(10, 25), e(4, 20), e(4, 5)), seenUntil = 10)
        assertEquals(listOf(20L, 30L), out.map { it.first.time })
    }

    @Test fun theIncidentIsSanitizedAndGroupedByReason() {
        val i = ExitHistory.incident(e(4, 1), ExitHistory.meaning(4))
        assertFalse(i.evidence.joinToString().contains("sk-abc"))
        assertEquals(i.fingerprint, ExitHistory.incident(e(4, 99), ExitHistory.meaning(4)).fingerprint)
        assertNotEquals(i.fingerprint, ExitHistory.incident(e(6, 1), ExitHistory.meaning(6)).fingerprint)
    }
}
