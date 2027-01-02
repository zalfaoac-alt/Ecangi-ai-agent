package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 5A fault 17/27: secrets never reach a stored or exported report. */
class SanitizeTest {
    @Test fun secretsAreMasked() {
        val raw = "HTTP 401 for https://api.x.com/v1/chat?key=sk-abc123def456ghi789jkl Bearer " +
            "eyJhbGciOiJIUzI1NiJ9.abc " +
            "api_key=AIzaSyA1234567890abcdefghijklmnop mail me at owner@example.com card 4111 1111 1111 1111 password: hunter2"
        val out = Sanitize.text(raw)
        listOf("sk-abc123", "eyJhbGci", "AIzaSyA", "owner@example.com", "4111 1111", "hunter2", "key=sk").forEach {
            assertFalse(it, out.contains(it)) }
        assertTrue(out.contains("HTTP 401")); assertTrue(out.contains("https://api.x.com/v1/chat?•••"))
    }

    @Test fun incidentObjectsReturnedToCallersAlsoSanitizeTheirHistory() {
        val marker = "client_secret=SYNTHETIC_HISTORY_VALUE"
        val i = Incident("fp", "provider", "r", Incident.Severity.P2, "title",
            history = listOf(Incident.Step(Incident.Status.DETECTED, 1L, marker)))
        val clean = Sanitize.incident(i)
        assertFalse(clean.history.single().build, "SYNTHETIC_HISTORY_VALUE" in clean.history.single().build)
        assertEquals(1L, clean.history.single().at)
    }

    @Test fun lengthIsBoundedAndEmptyIsEmpty() {
        assertEquals(400, Sanitize.text("a ".repeat(1000)).length)
        assertEquals("", Sanitize.text(null))
    }

    @Test fun framesKeepOnlyOurCode() {
        val e = RuntimeException("x").apply { stackTrace =
            arrayOf(StackTraceElement("java.lang.Thread", "run", "T.java", 1),
            StackTraceElement("org.ecangi.agent.iaaa.execution.TaskRunner", "advance", "TaskRunner.kt", 42)) }
        assertEquals(listOf("TaskRunner.advance:42"), Sanitize.frames(e))
    }
}
