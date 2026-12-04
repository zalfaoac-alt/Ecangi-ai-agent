package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class LiveTaskPanelTest {
    @Test fun onlySuccessfulLocalRowsDisplayAnAnswer() {
        val row = LiveTaskRow(3, "test", "COMPLETED", "private answer", true)
        assertEquals("private answer", row.displayResult)
        assertTrue(row.title.contains("3"))
        assertTrue(row.backgroundFinished)
        listOf("QUEUED", "RUNNING", "FAILED", "CANCELLED", "TIMED_OUT", "UNKNOWN").forEach {
            assertNull(row.copy(state = it).displayResult)
        }
        assertFalse(row.copy(state = "RUNNING").backgroundFinished)
        assertFalse(row.copy(background = false).backgroundFinished)
        assertNull(row.copy(localResult = "  ").displayResult)
    }
}
