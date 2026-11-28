package org.ecangi.agent.iaaa.diag
import org.junit.Assert.*
import org.junit.Test

class ComprehensiveAuditTest {
    @Test fun reportFreshnessRejectsWrongBuildAndInvalidTime() {
        val now = 100 * 3600000L
        assertTrue(ComprehensiveAudit.isCurrent("a", "a", now, now))
        assertTrue(ComprehensiveAudit.isCurrent("a", "a", now - 26 * 3600000L, now))
        assertFalse(ComprehensiveAudit.isCurrent("a", "a", now - 26 * 3600000L - 1, now))
        assertFalse(ComprehensiveAudit.isCurrent("a", "b", now, now))
        assertFalse(ComprehensiveAudit.isCurrent(null, "b", now, now))
        assertFalse(ComprehensiveAudit.isCurrent("a", "a", now + 1, now))
        assertFalse(ComprehensiveAudit.isCurrent("a", "a", 0, now))
    }
    @Test fun successfulInvocationDoesNotProveOverallHealth() {
        val report = ComprehensiveAudit.evaluate(true, true) { 0 }
        assertEquals(AuditRunner.Domain.values().toSet(), report.results.map { it.domain }.toSet())
        assertFalse(report.complete)
        assertFalse(report.healthy)
        assertEquals(AuditRunner.Status.PASS, report.results.single { it.id == "diagnostics.execution" }.status)
        assertEquals(AuditRunner.Status.NOT_TESTED, report.results.single { it.domain == AuditRunner.Domain.VOICE }.status)
    }
    @Test fun failedInvocationAndUnreadableLedgerAreExplicit() {
        val report = ComprehensiveAudit.evaluate(false, false) { error("must not read") }
        assertEquals(AuditRunner.Status.FAIL, report.results.single { it.id == "diagnostics.execution" }.status)
        assertEquals(AuditRunner.Status.UNKNOWN, report.results.single { it.id == "storage.incident-ledger" }.status)
        assertFalse(report.healthy)
    }
    @Test fun arithmeticProbeDetectsWrongResults() {
        assertEquals(AuditRunner.Status.FAIL, ComprehensiveAudit.arithmeticEvidence { _, _, _ -> 0.0 }.status)
    }
    @Test fun arithmeticProbeAcceptsCorrectResults() {
        val result = ComprehensiveAudit.arithmeticEvidence { op, a, b ->
            when (op) { "add" -> a+b; "subtract" -> a-b; "multiply" -> a*b; "divide" -> a/b; else -> error(op) }
        }
        assertEquals(AuditRunner.Status.PASS, result.status)
    }
    @Test fun redactionProbeRejectsLeakingOrBlankOutput() {
        assertEquals(AuditRunner.Status.FAIL, ComprehensiveAudit.redactionEvidence { it }.status)
        assertEquals(AuditRunner.Status.FAIL, ComprehensiveAudit.redactionEvidence { "" }.status)
    }
    @Test fun productionRedactionPassesSyntheticCases() {
        assertEquals(AuditRunner.Status.PASS, ComprehensiveAudit.redactionEvidence { Sanitize.text(it) }.status)
    }
    @Test fun historicalIncidentsDoNotProveCurrentCapability() {
        val report = ComprehensiveAudit.evaluate(true, true) { 3 }
        val history = report.results.filter { it.id.startsWith("history.") }
        assertEquals(5, history.size)
        assertTrue(history.all { it.status == AuditRunner.Status.UNKNOWN && it.detail.contains("3") })
    }
}
