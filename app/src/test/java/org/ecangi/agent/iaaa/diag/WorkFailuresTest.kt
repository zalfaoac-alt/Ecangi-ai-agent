package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkFailuresTest {
    private fun broken(): Throwable = runCatching { error("password=abc123secret") }.exceptionOrNull()!!

    @Test fun `a failed worker is one incident with its name and place, without what it was working on`() {
        val found = Diagnostics.workerIncident("org.ecangi.agent.iaaa.overnight.OvernightWorker",
            RuntimeException("wrapped", broken()))
        assertEquals(listOf("background", "worker-failed", Incident.Severity.P2),
            listOf(found.component, found.rule, found.severity))
        assertEquals("worker=OvernightWorker", found.evidence.first())
        assertTrue("${found.evidence}", found.evidence.any { "WorkFailuresTest.broken" in it })
        assertFalse("abc123secret" in found.toString())
        assertNotEquals(found.fingerprint, Diagnostics.workerIncident("OtherWorker",
            RuntimeException("wrapped", broken())).fingerprint)
    }

    @Test fun `a crash that was wrapped is reported where it began`() {
        val found = Diagnostics.crashIncident("main", IllegalStateException("outer", broken()))
        assertEquals("at WorkFailuresTest.broken", found.evidence.first { it.startsWith("at ") }.substringBefore(':'))
    }
}
