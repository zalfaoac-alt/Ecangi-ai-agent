package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExperienceObserverTest {
    private fun ran(name: String, output: String) = ReturnedToolResult.record(NativeToolCall("1", name, "{}"), output)
    private fun refused(name: String, code: String) = ToolExecutionRecord("1", name, false, code)

    @Test fun nativeReceiptsDecideWhatWorkedAndWhatFailed() {
        assertEquals(Outcome.WORKED, ExperienceObserver.outcome(ran("web_search", """{"results":[]}""")))
        assertEquals(Outcome.FAILED, ExperienceObserver.outcome(ran("web_search", """{"error":"timeout"}""")))
        assertEquals(Outcome.FAILED, ExperienceObserver.outcome(ran("web_search", "plain words")))
        assertEquals(Outcome.FAILED, ExperienceObserver.outcome(refused("web_search", "TOOL_FAILED:IOException")))
        assertEquals(Outcome.DECLINED, ExperienceObserver.outcome(refused("dial", "DENIED_BY_OWNER")))
    }

    @Test fun aCallThatNeverRanTeachesNothingAboutTheTool() {
        for (code in listOf("UNKNOWN_TOOL", "FORBIDDEN", "DUPLICATE_READ_CALL", "MODULE_DISABLED",
            "INVALID_ARGUMENT_JSON", "APPROVAL_REQUIRED_OR_DENIED", "FINANCIAL_ACTIONS_DISABLED",
            "OUTCOME_UNKNOWN_NO_RETRY"))
            assertNull(code, ExperienceObserver.outcome(refused("dial", code)))
        for (code in listOf("PERMISSION_DENIED", "STOPPED_BY_OWNER", "CANCELLED", "APPROVAL_DENIED"))
            assertNull(code, ExperienceObserver.outcome(ran("dial", """{"ok":false,"error":{"code":"$code"}}""")))
    }

    @Test fun anUnconfirmedEffectIsNeitherSuccessNorFailure() {
        val r = ran("remind_at", """{"ok":true}""")
        fun with(s: StepVerifier.Status) =
            ExperienceObserver.outcome(r.copy(actionVerdict = StepVerifier.Verdict(s, "t")))
        assertNull(with(StepVerifier.Status.UNCONFIRMED))
        assertEquals(Outcome.FAILED, with(StepVerifier.Status.FAILED))
        assertEquals(Outcome.WORKED, with(StepVerifier.Status.VERIFIED))
    }

    @Test fun aRequestCountsEachToolOnceAndHisRefusalOutweighsTheRest() {
        val fail = ran("read_web_page", """{"error":"blocked"}""")
        val good = ran("read_web_page", """{"sourceId":"s"}""")
        assertEquals(mapOf("read_web_page" to Outcome.FAILED), ExperienceObserver.outcomes(List(10) { fail }))
        assertEquals(mapOf("read_web_page" to Outcome.WORKED), ExperienceObserver.outcomes(listOf(fail, good, fail)))
        assertEquals(mapOf("dial" to Outcome.DECLINED),
            ExperienceObserver.outcomes(listOf(ran("dial", """{"ok":true}"""), refused("dial", "DENIED_BY_OWNER"))))
        assertEquals(emptyMap<String, Outcome>(),
            ExperienceObserver.outcomes(listOf(refused("made up name", "TOOL_FAILED:X"), refused("dial", "FORBIDDEN"))))
    }
}
