package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.diag.Incident.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitHistoryMoreTest {
    @Test fun faultsAreRankedAndNormalStopsAreNotFaults() {
        listOf(4, 5, 6, 7).forEach { assertEquals(Severity.P1, ExitHistory.meaning(it).severity) }
        assertEquals(Severity.P2, ExitHistory.meaning(9).severity)
        listOf(3, 2, 12).forEach { assertEquals(Severity.P3, ExitHistory.meaning(it).severity) }
        listOf(14, 8, 10, 11, 1, 15, 16).forEach {
            assertEquals(Severity.P4, ExitHistory.meaning(it).severity)
            assertFalse(ExitHistory.meaning(it).fault)
        }
        listOf(4, 5, 6, 7, 9, 3, 2, 12).forEach { assertTrue(ExitHistory.meaning(it).fault) }
    }

    @Test fun anUnknownReasonIsNamedAndNeverAFault() {
        val unknown = ExitHistory.meaning(99)
        assertEquals("other or unknown (99)", unknown.label)
        assertFalse(unknown.fault)
        assertEquals("stopped by the owner", ExitHistory.meaning(10).label)
    }
}
