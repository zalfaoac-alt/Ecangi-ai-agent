package org.ecangi.agent.iaaa.diag

import org.junit.Assert.*
import org.junit.Test

class AuditRunnerTest {
    private fun probe(domain: AuditRunner.Domain, status: AuditRunner.Status = AuditRunner.Status.PASS) =
        AuditRunner.Probe(domain.name, domain) { AuditRunner.Evidence(status, "synthetic evidence") }

    @Test fun fabricatedEmptyOrPartialReportCannotBeHealthy() {
        assertFalse(AuditRunner.Report(emptyList()).healthy)
        val full = AuditRunner.run(AuditRunner.Domain.values().map { probe(it) })
        assertFalse(AuditRunner.Report(full.results.dropLast(1)).healthy)
        assertFalse(AuditRunner.Report(full.results + full.results.first()).healthy)
        assertFalse(AuditRunner.Report(full.results.map { it.copy(detail = "") }).healthy)
    }

    @Test fun missingDomainsNeverPass() {
        val report = AuditRunner.run(emptyList())
        assertEquals(AuditRunner.Domain.values().size, report.results.size)
        assertTrue(report.results.all { it.status == AuditRunner.Status.NOT_TESTED })
        assertFalse(report.complete)
        assertFalse(report.healthy)
    }

    @Test fun allPassingDomainsAreHealthy() {
        val report = AuditRunner.run(AuditRunner.Domain.values().map { probe(it) })
        assertTrue(report.complete)
        assertTrue(report.healthy)
    }

    @Test fun confirmedFailureIsNotHealthy() {
        val report = AuditRunner.run(AuditRunner.Domain.values().map {
            probe(it, if (it == AuditRunner.Domain.MEMORY) AuditRunner.Status.FAIL else AuditRunner.Status.PASS)
        })
        assertTrue(report.complete)
        assertFalse(report.healthy)
    }

    @Test fun exceptionAndBlankEvidenceAreUnknown() {
        val report = AuditRunner.run(listOf(
            AuditRunner.Probe("throws", AuditRunner.Domain.MEMORY) { error("private detail") },
            AuditRunner.Probe("blank", AuditRunner.Domain.VOICE) { AuditRunner.Evidence(AuditRunner.Status.PASS, "") }
        ))
        assertEquals(2, report.results.count { it.status == AuditRunner.Status.UNKNOWN })
        assertFalse(report.healthy)
        assertFalse(report.results.any { it.detail.contains("private detail") })
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateProbeIdsRejected() {
        val p = probe(AuditRunner.Domain.MEMORY)
        AuditRunner.run(listOf(p, p))
    }

    @Test(expected = java.util.concurrent.CancellationException::class)
    fun cancellationPropagates() {
        AuditRunner.run(listOf(AuditRunner.Probe("cancel", AuditRunner.Domain.VOICE) {
            throw java.util.concurrent.CancellationException()
        }))
    }
}
