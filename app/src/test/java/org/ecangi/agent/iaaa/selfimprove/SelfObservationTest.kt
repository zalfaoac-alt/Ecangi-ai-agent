package org.ecangi.agent.iaaa.selfimprove

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.*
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
