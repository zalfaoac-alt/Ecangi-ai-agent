package org.ecangi.agent.iaaa.diag

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.TemporaryChat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsMoreTest {
    private fun ownFrame(method: String) = StackTraceElement("org.ecangi.agent.iaaa.Fixture", method, "Fixture.kt", 7)

    @Test fun theBuildIdCarriesNameShaAndNumber() {
        val build = Diagnostics.build
        assertTrue(build, build.contains("@"))
        assertTrue(build, build.contains("#"))
        assertTrue(Incident.buildNumber(build) >= 0)
    }

    @Test fun aCrashIsAP1IncidentNamedAfterItsRootCause() {
        val root = IllegalArgumentException("bad value")
        val top = RuntimeException("wrapper", root)
        root.stackTrace = arrayOf(ownFrame("run"), ownFrame("again"))
        val incident = Diagnostics.crashIncident("worker-1", top)
        assertEquals("crash", incident.component)
        assertEquals("uncaught", incident.rule)
        assertEquals(Incident.Severity.P1, incident.severity)
        assertEquals("The app crashed: IllegalArgumentException", incident.title)
        assertEquals("no uncaught exception", incident.expected)
        assertEquals("bad value", incident.observed)
        assertEquals(Incident.Cause.PROBABLE, incident.cause)
    }

    @Test fun theEvidenceListsThreadExceptionAndOwnFramesOnly() {
        val error = IllegalStateException("boom")
        val foreign = StackTraceElement("java.util.ArrayList", "get", "ArrayList.java", 1)
        error.stackTrace = arrayOf(foreign, ownFrame("run"))
        val evidence = Diagnostics.crashIncident("main", error).evidence
        assertEquals("thread=main", evidence[0])
        assertEquals("exception=java.lang.IllegalStateException", evidence[1])
        assertEquals(listOf("at Fixture.run:7"), evidence.drop(2))
    }

    @Test fun aLongMessageAndAThreadNameAreShortened() {
        val error = RuntimeException("word ".repeat(200)).apply { stackTrace = emptyArray() }
        val incident = Diagnostics.crashIncident("worker ".repeat(20), error)
        assertEquals(200, incident.observed.length)
        assertEquals("thread=" + "worker ".repeat(20).trim().take(40), incident.evidence.first())
        assertEquals(Incident.Cause.INSUFFICIENT_EVIDENCE, incident.cause)
    }

    @Test fun sameRootCauseAndFramesShareAFingerprintButAnotherTypeDoesNot() {
        val frames = arrayOf(ownFrame("run"))
        val one = IllegalStateException("a").apply { stackTrace = frames }
        val two = IllegalStateException("b").apply { stackTrace = frames }
        val other = UnsupportedOperationException("a").apply { stackTrace = frames }
        assertEquals(Diagnostics.crashIncident("x", one).fingerprint, Diagnostics.crashIncident("y", two).fingerprint)
        val oneFingerprint = Diagnostics.crashIncident("x", one).fingerprint
        assertFalse(oneFingerprint == Diagnostics.crashIncident("x", other).fingerprint)
    }

    @Test fun aToolFailureInATemporaryChatIsNeverRecordedAndNeverThrows() = runBlocking {
        withContext(TemporaryChat) { Diagnostics.toolFailed("read_saved_file", "NOT_FOUND") }
        Unit
    }
}
