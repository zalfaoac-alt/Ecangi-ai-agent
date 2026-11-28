package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.diag.HealthReport.Overall
import org.ecangi.agent.iaaa.diag.Incident.Severity
import org.junit.Assert.*
import org.junit.Test

/** Phase 5A: never "healthy" on stale or partial checks; exports are sanitized and point at files. */
class HealthReportTest {
    private val now = 10L * HealthReport.STALE_MS
    private fun inc(sev: Severity, status: Incident.Status = Incident.Status.DETECTED) =
        Incident("fp$sev$status", "execution", "r", sev, "title", "exp", "obs sk-abcdefghijklmnopqrstuvwxyz", listOf("key=AIzaSy1234567890abcdefghij"), status = status)

    @Test fun overallState() {
        assertEquals(Overall.HEALTHY, HealthReport.overall(emptyList(), now - 1000, now, true))
        assertEquals(Overall.UNKNOWN, HealthReport.overall(emptyList(), null, now, true))
        assertEquals(Overall.UNKNOWN, HealthReport.overall(emptyList(), now - HealthReport.STALE_MS - 1, now, true))
        assertEquals(Overall.UNKNOWN, HealthReport.overall(emptyList(), now - 1000, now, exitCoverage = false))
        assertEquals(Overall.ATTENTION, HealthReport.overall(listOf(inc(Severity.P2)), now - 1000, now, true))
        assertEquals(Overall.HEALTHY, HealthReport.overall(listOf(inc(Severity.P3)), now - 1000, now, true))
        assertEquals(Overall.CRITICAL, HealthReport.overall(listOf(inc(Severity.P0)), now - 1000, now, true))
        assertEquals(Overall.HEALTHY, HealthReport.overall(listOf(inc(Severity.P0, Incident.Status.VERIFIED_RESOLVED)), now - 1000, now, true))
    }

    @Test fun exportsAreSanitizedAndPointAtFiles() {
        val md = HealthReport.markdown(listOf(inc(Severity.P1)), Overall.ATTENTION, "v@abc", now, true, "memory (PSS): 1 KB (MEASURED)")
        val js = HealthReport.json(listOf(inc(Severity.P1)), Overall.ATTENTION, "v@abc", now)
        listOf(md, js).forEach { assertFalse(it.contains("sk-abcdef")); assertFalse(it.contains("AIzaSy12")) }
        assertTrue(md.contains("look first at: iaaa/execution/TaskRunner.kt")); assertTrue(md.contains("Not covered"))
        assertTrue(md.contains("memory (PSS)")); assertTrue(js.contains("\"severity\": \"P1\""))
    }
}
