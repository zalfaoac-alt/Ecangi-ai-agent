package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

class ExperienceObserverTest {
    private fun ran(name: String, output: String) = ReturnedToolResult.record(NativeToolCall("1", name, "{}"), output)
    private fun refused(name: String, code: String) = ToolExecutionRecord("1", name, false, code)

    private fun page(code: Int) = """{"success":false,"httpCode":$code,"failureReason":"http_error"}"""

    /** Found in the deep audit: these were counted against the tool and could brand a good one as weak. */
    @Test fun aWrongInputAMissingItemOrALostNetworkIsNotAWeakTool() {
        for (code in listOf("INVALID_ARGUMENT", "NOT_FOUND", "NEEDS_OWNER", "TAP_SCREEN_CHANGED", "INVALID_PLAN",
            "NO_NETWORK", "WHATSAPP_NOT_INSTALLED", "AUTH", "AUTHENTICATION_REQUIRED", "UNSUPPORTED"))
            assertNull(code, ExperienceObserver.outcome(ran("x", """{"ok":false,"error":{"code":"$code"}}""")))
        for (code in listOf(401, 403, 404))
            assertNull("$code", ExperienceObserver.outcome(ran("read_web_page", page(code))))
        assertNull(ExperienceObserver.outcome(ran("forget", """{"status":"error","reason":"missing id or key"}""")))
        assertNull(ExperienceObserver.outcome(ran("x", "plain words")))
        for (crash in listOf("IllegalArgumentException", "JSONException", "UnknownHostException"))
            assertNull(crash, ExperienceObserver.outcome(refused("x", "TOOL_FAILED:$crash")))
    }

    /** Found in the deep audit: five refused searches would have become a rule against searching. */
    @Test fun refusingASearchOrASaveNeverTeachesHimToSearchOrRememberLess() {
        for (tool in listOf("web_search", "read_web_page", "mcp_read", "council_ask", "remember", "save_to_file",
            "learn_lesson", "unknown_tool"))
            assertNull(tool, ExperienceObserver.outcome(refused(tool, "DENIED_BY_OWNER")))
        for (tool in listOf("dial", "forget", "photos_trash", "photos_share", "send_email"))
            assertEquals(tool, Outcome.DECLINED, ExperienceObserver.outcome(refused(tool, "DENIED_BY_OWNER")))
    }

    /** Found in the deep audit: the daily brief runs through the same chat path and was counted as his morning. */
    @Test fun onlyARequestHeTypedAndIsWaitingForCounts() {
        val typed = PhoneIntents.Owner("ما الطقس؟")
        assertTrue(ExperienceObserver.his(typed))
        assertFalse(ExperienceObserver.his(typed + PhoneIntents.Unattended))
        assertFalse(ExperienceObserver.his(typed + TemporaryChat))
        assertFalse(ExperienceObserver.his(EmptyCoroutineContext))
        assertFalse(ExperienceObserver.his(PhoneIntents.Owner(" ")))
    }

    @Test fun nativeReceiptsDecideWhatWorkedAndWhatFailed() {
        assertEquals(Outcome.WORKED, ExperienceObserver.outcome(ran("web_search", """{"results":[]}""")))
        val timeout = """{"ok":false,"error":{"code":"TIMEOUT"}}"""
        assertEquals(Outcome.FAILED, ExperienceObserver.outcome(ran("web_search", timeout)))
        assertEquals(Outcome.FAILED, ExperienceObserver.outcome(ran("read_web_page", page(503))))
        for (crash in listOf("SocketTimeoutException", "IOException", "IllegalStateException"))
            assertEquals(crash, Outcome.FAILED, ExperienceObserver.outcome(refused("web_search", "TOOL_FAILED:$crash")))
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
        assertNull("a verdict without a proven fault does not blame the tool", with(StepVerifier.Status.FAILED))
        assertEquals(Outcome.WORKED, with(StepVerifier.Status.VERIFIED))
    }

    @Test fun aRequestCountsEachToolOnceByHowItEnded() {
        val fail = ran("read_web_page", page(503))
        val good = ran("read_web_page", """{"sourceId":"s"}""")
        assertEquals(mapOf("read_web_page" to Outcome.FAILED), ExperienceObserver.outcomes(List(10) { fail }))
        assertEquals(mapOf("read_web_page" to Outcome.WORKED), ExperienceObserver.outcomes(listOf(fail, good, fail)))
        val no = refused("dial", "DENIED_BY_OWNER")
        assertEquals("refused, corrected, then accepted is accepted", mapOf("dial" to Outcome.WORKED),
            ExperienceObserver.outcomes(listOf(no, ran("dial", """{"ok":true}"""))))
        assertEquals(mapOf("dial" to Outcome.DECLINED), ExperienceObserver.outcomes(listOf(no, no)))
        assertEquals(emptyMap<String, Outcome>(),
            ExperienceObserver.outcomes(listOf(
                refused("made up name", "TOOL_FAILED:IOException"), refused("dial", "FORBIDDEN"))))
    }
}
