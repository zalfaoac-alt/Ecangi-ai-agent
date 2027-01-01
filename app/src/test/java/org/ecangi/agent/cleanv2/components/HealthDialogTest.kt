package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.diag.Incident
import org.ecangi.agent.iaaa.diag.Incident.Severity
import org.junit.Assert.assertEquals
import org.junit.Test

class HealthDialogTest {
    private fun i(id: String, sev: Severity, last: Long, status: Incident.Status = Incident.Status.DETECTED) =
        Incident(id, "c", "r", sev, "t", lastSeen = last, status = status)

    @Test fun mostSevereFirstThenNewest_resolvedHidden() {
        val list = listOf(i("p2old", Severity.P2, 1), i("p0", Severity.P0, 0), i("p2new", Severity.P2, 5),
            i("done", Severity.P0, 9, Incident.Status.VERIFIED_RESOLVED))
        assertEquals(listOf("p0", "p2new", "p2old"), openFirst(list).map { it.fingerprint })
    }
}
