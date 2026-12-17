package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.diag.Incident
import org.junit.Assert.*
import org.junit.Test

class VoiceDiagnosticsTest {
    @Test fun groupsRepeatedSignalsAndUsesNumericEvidenceOnly() {
        val a = VoiceDiagnostics.incident(VoiceDiagnostics.Event.STT, 9)
        val b = VoiceDiagnostics.incident(VoiceDiagnostics.Event.STT, 9)
        assertEquals(a.fingerprint, b.fingerprint)
        assertEquals(listOf("code=9"), a.evidence)
        assertTrue(VoiceDiagnostics.incident(VoiceDiagnostics.Event.STT, 1234567).evidence.isEmpty())
    }

    @Test fun missingPcmProofDoesNotAssertAnAcousticDefect() {
        val incident = VoiceDiagnostics.incident(VoiceDiagnostics.Event.PREFIX_UNPROVEN)
        assertEquals(Incident.Cause.INSUFFICIENT_EVIDENCE, incident.cause)
        assertEquals("voice", incident.component)
    }
}
