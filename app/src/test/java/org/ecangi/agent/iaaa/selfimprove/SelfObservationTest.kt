package org.ecangi.agent.iaaa.selfimprove

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SelfObservationTest {
    private fun log() = FailureLog(File(createTempDir(), "log.json"))

    @Test fun failedToolsLowShareAndErrorsAreRecorded() {
        val log = log()
        val failed = ToolExecutionRecord("1", "read_web_page", false,
            """{"url":"https://www.iea.org/x","success":false,"failureReason":"HTTP 403"}""")
        SelfObservation.observe(log, "solar in Lebanon", AgentAnswer("{}", listOf(failed), 2), backedShare = 0.4)
        SelfObservation.observeError(log, "hello", java.io.IOException("DeepSeek HTTP 402: Insufficient Balance"))
        val events = log.all()
        assertEquals(listOf("read_web_page:www.iea.org", "research", "HTTP 402"), events.map { it.key })
        assertEquals("solar in Lebanon — HTTP 403", events[0].example)
    }

    @Test fun tapDiagnosticSurvivesALongQuestionInTheLocalLog() {
        val log = log()
        val failed = ToolExecutionRecord("tap", "screen_tap", false,
            """{"success":false,"failureReason":"screen_changed"}""")
        SelfObservation.observe(log, "open settings ".repeat(40), AgentAnswer("{}", listOf(failed), 2),
            backedShare = null)
        val event = log.all().single()
        assertEquals("screen_tap", event.key)
        assertTrue(event.example.startsWith("screen_changed — open settings"))
        assertEquals(FailureLog.MAX_EXAMPLE, event.example.length)
    }

    @Test fun withheldReplayDoesNotCountAsAnotherFailedTap() {
        val log = log()
        val first = ToolExecutionRecord("tap1", "screen_tap", false,
            """{"ok":false,"error":{"code":"PERMISSION_DENIED"}}""")
        val withheld = ToolExecutionRecord("tap2", "screen_tap", false,
            "TAP_PREVIOUS_OUTCOME_UNVERIFIED: Ask the owner to check the result; do not repeat the tap.")
        // Gate refusal has a nested reason; a rate-limit on uncertain gestures is not another Android tap.
        SelfObservation.observe(log, "open settings", AgentAnswer("{}", listOf(first, withheld), 2), backedShare = null)
        assertEquals("PERMISSION_DENIED — open settings", log.all().single().example)
    }

    @Test fun providerFailureAnswerIsRecordedOnce() {
        val log = log()
        SelfObservation.observe(log, "q", ProviderFailure.answer("q", 1), backedShare = null)
        assertEquals(listOf(FailureLog.Kind.PROVIDER_ERROR), log.all().map { it.kind })
    }

    @Test fun goodAnswersRecordNothing() {
        val log = log()
        SelfObservation.observe(log, "q", AgentAnswer("{}", emptyList(), 1), backedShare = 0.95)
        assertTrue(log.all().isEmpty())
    }
}
