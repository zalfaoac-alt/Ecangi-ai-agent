package org.ecangi.agent.iaaa.selfcheck

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    @Test fun corruptRecordAppearsAsInsufficientEvidenceWithoutEchoingBytes() {
        val root = Files.createTempDirectory("turn-trace-corrupt").toFile()
        try {
            val store = TurnTraceStore(root) { 100_000 }
            root.resolve("100000-00000000-0000-0000-0000-000000000001.json").writeText("invalid mail text")
            val witness = store.incidents().single()
            assertEquals("INSUFFICIENT_EVIDENCE", witness.getString("evidence_status"))
            assertEquals("CORRUPT_TRACE", witness.getString("error.type"))
            assertFalse(witness.toString().contains("invalid mail text"))
        } finally { root.deleteRecursively() }
    }

    @Test fun otherwiseSuccessfulRecordWithGapDuplicateOrReorderingIsInsufficient() {
        val root = Files.createTempDirectory("turn-trace-sequence").toFile()
        try {
            val store = TurnTraceStore(root) { 100_000 }
            val trace = TurnTrace("1.2.3", "abc1234", 100_000)
            trace.model(0, 1, null)
            trace.model(0, 1, null)
            store.record(trace, "chat", false, "en", null, 2)
            val file = root.listFiles()!!.single()
            val original = file.readText()
            for ((first, second) in listOf(0 to 2, 0 to 0, 1 to 0)) {
                val changed = org.json.JSONObject(original)
                changed.getJSONArray("spans").getJSONObject(0).put("event_index", first)
                changed.getJSONArray("spans").getJSONObject(1).put("event_index", second)
                file.writeText(changed.toString())
                val witness = store.incidents().single()
                assertEquals("INSUFFICIENT_EVIDENCE", witness.getString("evidence_status"))
                assertEquals("TRACE_SEQUENCE_INVALID", witness.getString("error.type"))
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun interruptedTurnMarkerSurvivesReopenAndCompletedTurnReplacesIt() {
        val root = Files.createTempDirectory("turn-trace-interrupted").toFile()
        try {
            val store = TurnTraceStore(root) { 100_000 }
            val trace = TurnTrace("1.2.3", "abc1234", 100_000)
            val pending = store.begin(trace)
            val reopened = TurnTraceStore(root) { 100_001 }
            val witness = reopened.incidents().single()
            assertEquals("TRACE_INCOMPLETE", witness.getString("error.type"))
            assertEquals("INSUFFICIENT_EVIDENCE", witness.getString("evidence_status"))
            trace.model(0, 1, null)
            store.record(trace, "chat", false, "en", null, 1, pending)
            assertEquals(1, root.listFiles()!!.size)
            assertTrue(reopened.incidents().isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun anExpectedDirectoryThatCannotBeListedIsNotAnEmptyHealthyHistory() {
        val root = Files.createTempDirectory("audit-store-unavailable").toFile()
        try {
            val tracePath = root.resolve("turn-trace")
            assertTrue("A truly absent store is not a storage fault.", TurnTraceStore(tracePath).incidents().isEmpty())
            tracePath.writeText("synthetic sentinel; must not echo")
            val evidence = TurnTraceStore(tracePath) { 100_000 }.incidents()
            assertEquals("An unavailable store must appear as an evidence gap.", 1, evidence.size)
            val marker = evidence.single()
            assertFalse(marker.getBoolean("trace_complete"))
            assertEquals("TRACE_STORE_UNAVAILABLE", marker.getString("error.type"))
            assertFalse(marker.toString().contains("synthetic sentinel"))
            val report = AuditReport.render(evidence, emptyList(), null, java.time.Instant.EPOCH,
                java.time.ZoneOffset.UTC)
            assertTrue(report.executive.contains("INCOMPLETE AUDIT"))
            assertTrue(report.technical.contains("TRACE_STORE_UNAVAILABLE"))
            assertEquals("synthetic sentinel; must not echo", tracePath.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun truncatedSpanBudgetCannotBecomeEvidenceOfSuccess() {
        val root = Files.createTempDirectory("turn-trace-truncated").toFile()
        try {
            val store = TurnTraceStore(root) { 100_000 }
            val trace = TurnTrace("1.2.3", "abc1234", 100_000)
            repeat(130) { trace.model(0, 1, null) }
            store.record(trace, "chat", false, "en", null, 130)
            val witness = store.incidents().single()
            assertEquals("TRACE_INCOMPLETE", witness.getString("error.type"))
            assertEquals(false, witness.getBoolean("trace_complete"))
        } finally { root.deleteRecursively() }
    }
}
