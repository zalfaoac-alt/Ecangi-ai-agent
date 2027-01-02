package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IncidentTest {
    @Test fun theFingerprintIsStableAndUsesOnlyTheTopThreeFrames() {
        val a = Incident.fingerprint("crash", "uncaught", "IllegalState", listOf("A.f:1", "B.g:2", "C.h:3", "D.i:4"))
        assertEquals(a, Incident.fingerprint("crash", "uncaught", "IllegalState",
            listOf("A.f:1", "B.g:2", "C.h:3", "Z.z:9")))
        assertNotEquals(a, Incident.fingerprint("crash", "uncaught", "IllegalState", listOf("A.f:1", "B.g:2", "X.h:3")))
        assertNotEquals(a, Incident.fingerprint("crash", "uncaught", "OutOfMemory", listOf("A.f:1", "B.g:2", "C.h:3")))
        assertEquals(16, a.length)
    }

    @Test fun everyComponentUsedByTheRulesPointsAtFiles() {
        val components = IntegrityRules.ALL.map { it.component }.toSet() +
            setOf("crash", "process", "provider", "storage", "diagnostics")
        components.forEach { assertTrue(it, Incident.FILES.containsKey(it)) }
    }

    @Test fun onlyVerifiedResolvedIsClosed() {
        Incident.Status.values().forEach { s -> assertEquals(s != Incident.Status.VERIFIED_RESOLVED,
            Incident("f", "c", "r", Incident.Severity.P2, "t", status = s).open) }
    }
}
