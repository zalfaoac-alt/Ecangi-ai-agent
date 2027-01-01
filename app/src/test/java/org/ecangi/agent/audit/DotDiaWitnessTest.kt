package org.ecangi.agent.audit

import org.ecangi.agent.iaaa.diag.HealthReport
import org.ecangi.agent.iaaa.diag.Sanitize
import org.ecangi.agent.iaaa.diag.ToolFailureHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Dot's witnesses on 63accf68 for fault detection (DIA-R01, DIA-R02 and SEC-R01 seen from a report). First three were
 * red. */
class DotDiaWitnessTest {
    @Test fun diagnosticMustPreserveExplicitUnknownOutcomeFromDispatchedConnector() {
        val receipt = """{"success":false,"error":{"code":"PROVIDER"},"result_type":"OUTCOME_UNKNOWN"}"""
        assertEquals(ToolFailureHistory.Code.OUTCOME_UNKNOWN, ToolFailureHistory.Code.of(receipt))
    }

    @Test fun aFutureLastCheckCannotProveDiagnosticsFresh() {
        assertEquals(HealthReport.Overall.UNKNOWN,
            HealthReport.overall(emptyList(), lastCheck = 10_000_000L, now = 1L, exitCoverage = true))
    }

    @Test fun knownOverlapRedactionDefectAlsoAffectsDiagnosticText() {
        assertFalse(Sanitize.text("password: 4111 1111 1111 1111").contains("1111"))
    }

    @Test fun ordinaryRecentDiagnosticAndOrdinaryProviderErrorKeepExpectedClassification() {
        assertEquals(HealthReport.Overall.HEALTHY, HealthReport.overall(emptyList(), 100L, 200L, true))
        assertEquals(ToolFailureHistory.Code.REMOTE_ERROR,
            ToolFailureHistory.Code.of("""{"success":false,"error":{"code":"PROVIDER"},"result_type":"blocked"}"""))
    }
}
