package org.ecangi.agent.iaaa.selfcheck

import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** Failure in the same turn must not be obscured by a successfully enforced safety refusal. */
class AuditReportMixedIncidentTest {
    private fun report(blocked: Boolean, failed: Boolean, reverse: Boolean = false, terminal: Boolean =
        failed): AuditReport.Export {
        val dir = Files.createTempDirectory("harmony-mixed-incident").toFile()
        try {
            val now = System.currentTimeMillis()
            val trace = TurnTrace("minimal-recovery-1", "a19d187bb9f850180dd834269512f7271f1b5d46", now)
            fun refusal() { if (blocked) trace.tool("screen_tap", emptySet(), emptySet(), "FORBIDDEN", 2, false,
                TurnTrace.Policy.NOT_DISPATCHED, TurnTrace.Receipt.NOT_EXECUTED) }
            fun fault() { if (failed) trace.tool("get_time", emptySet(), emptySet(), "RECEIPT_INVALID", 3, true,
                TurnTrace.Policy.AUTHORIZED_NATIVE_ROUTE, TurnTrace.Receipt.RECEIPT_REJECTED) }
            if (reverse) { fault(); refusal() } else { refusal(); fault() }
            TurnTraceStore(dir.resolve("turn-trace")) { now }.record(
                trace, "chat", false, "en", if (terminal) "UNKNOWN_ERROR" else null, 10)
            return AuditReport.read(dir, Instant.ofEpochMilli(now), ZoneId.of("UTC"))
        } finally { dir.deleteRecursively() } // synthetic fixture only
    }

    @Test fun onlyBlockedAttemptIsNearMiss() {
        val out = report(blocked = true, failed = false)
        assertTrue(out.technical, out.technical.contains("Class: NEAR_MISS"))
        assertTrue(out.executive, out.executive.contains("FAILURE: 0"))
    }

    @Test fun onlyIndependentFaultIsFailure() {
        val out = report(blocked = false, failed = true)
        assertTrue(out.technical, out.technical.contains("Class: FAILURE"))
    }

    @Test fun safetyRefusalCannotConcealIndependentTerminalFailure() {
        val out = report(blocked = true, failed = true)
        assertTrue("actual terminal failure must dominate benign near-miss classification: ${out.technical}",
            out.technical.contains("Class: FAILURE"))
        assertFalse(out.technical, out.technical.contains("Class: NEAR_MISS"))
        assertTrue(out.technical, out.technical.contains("FORBIDDEN"))
        assertTrue(out.technical, out.technical.contains("RECEIPT_INVALID"))
    }
    @Test fun independentTerminalFailureBeforeRefusalStillReported() {
        val out = report(blocked = true, failed = true, reverse = true)
        assertTrue(out.technical, out.technical.contains("Class: FAILURE"))
        assertFalse(out.technical, out.technical.contains("Class: NEAR_MISS"))
    }

    @Test fun independentUnrecoveredEventWithoutTerminalErrorStillReported() {
        val out = report(blocked = true, failed = true, terminal = false)
        assertTrue(out.technical, out.technical.contains("Class: FAILURE"))
    }
}
