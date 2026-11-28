package org.ecangi.agent.iaaa.diag

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Frozen supplemental fault injection suite. Synthetic inputs only. */
class AuditFaultHoldoutTest {
    private fun good() = AuditRunner.Domain.values().map {
        AuditRunner.Result(it.name, it, AuditRunner.Status.PASS, "synthetic observation")
    }
    @Test fun H01_missingSingleDomain() { assertFalse(AuditRunner.Report(good().drop(1)).healthy) }
    @Test fun H02_duplicateAcrossDomains() {
        val rows = good().toMutableList()
        rows[1] = rows[1].copy(id = rows[0].id)
        assertFalse(AuditRunner.Report(rows).healthy)
    }
    @Test fun H03_unknownWithPositiveText() {
        assertFalse(AuditRunner.Report(good().map { it.copy(status = AuditRunner.Status.UNKNOWN, detail = "all good") }).healthy)
    }
    @Test fun H04_whitespaceEvidence() {
        assertFalse(AuditRunner.Report(good().map { it.copy(detail = "  ") }).healthy)
    }
    @Test fun H05_negativeDuration() {
        assertFalse(AuditRunner.Report(good().map { it.copy(durationMs = -1) }).healthy)
    }
    @Test fun H06_validControl() { assertTrue(AuditRunner.Report(good()).healthy) }
    @Test fun H07_secretInException() {
        val report = AuditRunner.run(listOf(AuditRunner.Probe("fault", AuditRunner.Domain.SECURITY) {
            throw IllegalStateException("password=syntheticPrivate123")
        }))
        val row = report.results.single { it.id == "fault" }
        assertEquals(AuditRunner.Status.UNKNOWN, row.status)
        assertFalse(row.detail.contains("syntheticPrivate123"))
    }
    @Test fun H08_timeoutIgnoringInterrupt() {
        val release = CountDownLatch(1)
        try {
            val report = AuditRunner.run(listOf(AuditRunner.Probe("stuck", AuditRunner.Domain.MEMORY) {
                while (release.count > 0) {
                    try { release.await(20, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
                }
                AuditRunner.Evidence(AuditRunner.Status.PASS, "late")
            }), timeoutMs = 50)
            assertEquals(AuditRunner.Status.UNKNOWN, report.results.single { it.id == "stuck" }.status)
            assertFalse(report.healthy)
        } finally { release.countDown() }
    }
    @Test fun H09_reservedMissingId() {
        val probes = AuditRunner.Domain.values().map {
            AuditRunner.Probe("missing:" + it.name, it) { AuditRunner.Evidence(AuditRunner.Status.PASS, "synthetic") }
        }
        assertFalse(runCatching { AuditRunner.run(probes).healthy }.getOrDefault(false))
    }
    @Test fun H10_arithmeticNaN() {
        assertEquals(AuditRunner.Status.FAIL, ComprehensiveAudit.arithmeticEvidence { _,_,_ -> Double.NaN }.status)
    }
    @Test fun H11_redactionLeak() {
        assertEquals(AuditRunner.Status.FAIL, ComprehensiveAudit.redactionEvidence { it.replace("syntheticPass123", "***") }.status)
    }
    @Test fun H12_questionNotCommand() { assertFalse(ComprehensiveAudit.isCommand("كيف أبدأ الفحص الذاتي الشامل؟")) }
    @Test fun H13_negatedCommand() { assertFalse(ComprehensiveAudit.isCommand("لا تفحص نفسك")) }
    @Test fun H14_quotedCommand() { assertFalse(ComprehensiveAudit.isCommand("«افحص نفسك»")) }
    @Test fun H15_directCommand() { assertTrue(ComprehensiveAudit.isCommand("افحص نفسك بالكامل")) }
    @Test fun H16_oldBuildFreshTimestamp() { assertFalse(ComprehensiveAudit.isCurrent("old", "new", 100, 101)) }
    @Test fun H17_futureTimestamp() { assertFalse(ComprehensiveAudit.isCurrent("same", "same", 102, 101)) }
    @Test fun H18_currentReportControl() { assertTrue(ComprehensiveAudit.isCurrent("same", "same", 100, 101)) }
}
