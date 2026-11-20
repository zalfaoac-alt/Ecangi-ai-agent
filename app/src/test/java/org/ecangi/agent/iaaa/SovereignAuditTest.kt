package org.ecangi.agent.iaaa

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class SovereignAuditTest {
    private lateinit var tempFile: File
    private lateinit var audit: SovereignAudit

    @Before fun setup() {
        tempFile = File.createTempFile("audit_test", ".log").also { it.delete() }
        audit = SovereignAudit(tempFile)
    }
    @After fun teardown() { tempFile.delete() }

    @Test fun recordWritesLine() {
        audit.record(SovereignAudit.ActionType.MONEY, "send_payment", "10 USD")
        assertTrue(tempFile.exists())
        val lines = tempFile.readLines()
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("MONEY"))
        assertTrue(lines[0].contains("send_payment"))
    }

    @Test fun tailReturnsLastN() {
        repeat(5) { i -> audit.record(SovereignAudit.ActionType.APPROVED, "tool$i") }
        val tail = audit.tail(3)
        assertEquals(3, tail.size)
        assertTrue(tail.last().contains("tool4"))
    }

    @Test fun clearRemovesFile() {
        audit.record(SovereignAudit.ActionType.DENIED, "test")
        assertTrue(tempFile.exists())
        audit.clear()
        assertFalse(tempFile.exists())
    }

    @Test fun tailOnMissingFileReturnsEmpty() {
        tempFile.delete()
        assertTrue(audit.tail(10).isEmpty())
    }
}
