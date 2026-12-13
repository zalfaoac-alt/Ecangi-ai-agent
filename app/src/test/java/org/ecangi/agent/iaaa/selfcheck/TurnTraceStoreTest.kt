package org.ecangi.agent.iaaa.selfcheck

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class TurnTraceStoreTest {
    @Test fun sevenDayReportIncludesOnlyIncidentsAndPrunesOldFiles() {
        val root = Files.createTempDirectory("turn-trace-test").toFile()
        try {
            val week = 7L * 24 * 60 * 60 * 1000
            var now = week + 100_000
            val store = TurnTraceStore(root) { now }
            val old = TurnTrace("1.2.3", "abc1234", now)
            old.retry()
            val normal = TurnTrace("1.2.3", "abc1234", now)
            store.record(old, "chat", false, "en", null, 12)
            store.record(normal, "chat", false, "en", null, 14)
            assertEquals(1, store.incidents().size)
            assertEquals(2, root.listFiles()!!.size)
            now += week + 1
            assertTrue(store.incidents().isEmpty())
            assertEquals(0, root.listFiles()!!.size)
        } finally { root.deleteRecursively() }
    }

    @Test fun storedReportCannotRepeatFixtureValuesOrUnknownDiagnosticStrings() {
        val root = Files.createTempDirectory("turn-trace-content-test").toFile()
        try {
            val store = TurnTraceStore(root) { 100_000 }
            val trace = TurnTrace("1.2.3", "abc1234", 100_000)
            trace.tool("gmail_open", setOf("message_id", "private_fixture_token"), setOf("message_id"),
                "private fixture email body", 1)
            store.record(trace, "chat", false, "en", null, 2)
            val s = store.incidents().single().toString()
            assertTrue(s.contains("UNKNOWN_ERROR"))
            assertTrue(s.contains("message_id"))
            assertFalse(s.contains("private"))
            assertFalse(root.listFiles()!!.single().readText().contains("private"))
        } finally { root.deleteRecursively() }
    }
}
