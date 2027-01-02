package org.ecangi.agent.iaaa.governance

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.json.JSONObject

import org.ecangi.agent.iaaa.governance.ActionGate.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionGateTest {
    private fun ask(tool: String, text: String?, attended: Boolean = true, stopped: Boolean = false,
        earlier: String = "") =
        ActionGate.decide(Request(tool, text, earlier, attended, stopped))

    @Test fun stopBlocksEverything() {
        listOf("youtube_video", "read_calendar", "set_alarm", "dial", "screen_tap").forEach {
            assertEquals(it, "STOPPED_BY_OWNER", ask(it, "نبهني الساعة 7", stopped = true).code)
        }
    }

    @Test fun unattendedRunsMayOnlyRead() {
        assertTrue(ask("read_calendar", "كل يوم الساعة 7 قلي شو عندي", attended = false).allowed)
        assertFalse(ask("set_alarm", "كل يوم نبهني الساعة 7", attended = false).allowed)
        assertFalse(ask("screen_tap", "كل يوم افتح واتساب", attended = false).allowed)
    }

    // Owner protocol (Dec 10 2026, owner's decision after his build-770 phone test): his wording is free, so the gate
    // no longer checks words. It still requires his presence and a message of his; risk is the tier's job.
    @Test fun anyWordingOfHisRequestPassesTheGateAndRiskIsDecidedByTier() {
        assertTrue(ask("dial", "اتصل بأحمد").allowed)
        assertTrue(ask("compose_message", "جهّز رسالة واتساب نصها: مرحبا").allowed)
        assertTrue(ApprovalPolicy.asksFirst("dial", outsideContentSeen = false))          // a call still asks once
        assertFalse(ApprovalPolicy.asksFirst("compose_message", outsideContentSeen = false)) // preparing never asks
        assertFalse(ask("set_alarm", null).allowed)                                       // no owner message at all
    }

    @Test fun aFollowUpTurnIsHisOwnMessageAndSensitiveStepsStillAskByTier() {
        val requests = listOf(
            Triple("screen_tap", "شو الأخبار؟", "افتح الإعدادات"),
            Triple("screen_type", "oui", "open messages"),
            Triple("compose_message", "إيه", "send to Alex"),
            Triple("photos_share", "thanks", "share these photos"),
        )
        for ((tool, current, earlier) in requests) {
            assertTrue(tool, ask(tool, earlier).allowed)
            assertTrue(tool, ask(tool, current, earlier = earlier).allowed)
        }
        assertTrue(ApprovalPolicy.asksFirst("photos_share", outsideContentSeen = false))
    }

    @Test fun unknownToolsAreTreatedAsStrictly() {
        assertNull(ActionGate.categoryOf("delete_photos"))
        assertFalse(ask("delete_photos", "احذف الصور").allowed)   // never by itself: see the next test
    }

    @Test fun anUnclassifiedToolRunsOnceForEachYesAndNeverWithoutHim() = runBlocking {
        var runs = 0; var asked = 0; var answer = true
        val tool = object : NativeTool {
            override val definition = ToolDefinition("delete_photos", "x", JSONObject("""{"type":"object","properties":{}}"""))
            override suspend fun execute(arguments: JSONObject) = "done".also { runs++ }
        }
        val run = org.ecangi.agent.iaaa.composio.ComposioRun(object : org.ecangi.agent.iaaa.ToolAuthorization {
            override suspend fun approved(call: org.ecangi.agent.iaaa.NativeToolCall, arguments: JSONObject) =
                answer.also { asked++ }
        })
        val gated = ActionGate.guard(tool, org.ecangi.agent.iaaa.ToolPermission.READ_ONLY)
        withContext(run + PhoneIntents.Owner("احذف الصور")) {
            assertEquals("done", gated.execute(JSONObject()))
            answer = false
            assertTrue(ActionGate.isRefusal(gated.execute(JSONObject())))
        }
        withContext(run + PhoneIntents.Owner("x") + PhoneIntents.Unattended) { gated.execute(JSONObject()) }
        assertEquals(1, runs); assertEquals("nobody is asked when he is away", 2, asked)
    }

    @Test fun aPageCanNeverOrderTypingOrTappingInAnotherApp() {
        assertTrue(ask("screen_type", "افتح واتساب واكتب لأحمد مرحبا").allowed)
        assertTrue(ask("screen_tap", "open settings and turn on wifi").allowed)
        assertTrue(ask("screen_read", "شو مكتوب عالشاشة؟").allowed)
        // After a web page or document was read in the same request, typing or tapping asks him first.
        assertTrue(ApprovalPolicy.asksFirst("screen_type", outsideContentSeen = true))
        assertTrue(ApprovalPolicy.asksFirst("screen_tap", outsideContentSeen = true))
        assertFalse(ApprovalPolicy.asksFirst("screen_tap", outsideContentSeen = false))
    }

    @Test fun refusalsAreRecognizedForTheAudit() {
        assertTrue(ActionGate.isRefusal(org.ecangi.agent.iaaa.screen.ScreenPolicy.error("PERMISSION_DENIED", "x")))
        assertFalse(ActionGate.isRefusal("{\"ok\":true}"))
    }

    // Owner protocol (Dec 10 2026): the gate no longer judges whether his wording "orders" the screen; any message of
    // his passes it. A web page or document read in the same request makes taps and typing ask him first.
    @Test fun anyOfHisMessagesPassesTheGateAndOutsideContentMakesTheScreenAsk() {
        for (q in listOf("what do you think?", "نظّملي الصور", "fta7li l whatsapp", "اكتبلي رسالة لريتا",
            "organize my downloads"))
            assertTrue(q, ask("screen_tap", q).allowed)
        val p = org.ecangi.agent.iaaa.RunPolicy("find me the best laptop")
        p.observe("web_search", org.ecangi.agent.iaaa.ToolExecutionRecord("s", "web_search", true, """{"results":[]}"""))
        assertEquals(org.ecangi.agent.iaaa.RunPolicy.ASK, p.gate("screen_tap", declaredApproval = false))
    }
    @Test fun directModuleDispatchCannotWriteDuringAuditEvenWithAnAttendedOwner() = runBlocking {
        val owner = PhoneIntents.Owner("Synthetic owner request")
        val audit = SelfCheckBoundary.Session()
        for (name in listOf("task_start", "schedule_daily", "screen_tap", "composio_execute")) {
            var effects = 0
            val realBoundary = ActionGate.guard(object : NativeTool {
                override val definition = ToolDefinition(name, "", JSONObject())
                override suspend fun execute(arguments: JSONObject): String {
                    effects++
                    return """{"success":true}"""
                }
            })
            val refused = withContext(owner + audit) { realBoundary.execute(JSONObject()) }
            assertEquals(name, SelfCheckBoundary.BLOCKED, JSONObject(refused).optJSONObject("error")?.optString("code"))
            assertEquals(name, 0, effects)
            withContext(owner) { realBoundary.execute(JSONObject()) }
            assertEquals(name, 1, effects)
        }
    }
}
