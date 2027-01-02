package org.ecangi.agent.iaaa.governance

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner protocol, Dec 10 2026, from his own phone test of build 770: his wording is free, everyday actions run on
 * his word with no approval, only risky ones ask once, a refusal reads as "you declined", money is off.
 */
class OwnerProtocolTest {
    /** Calls the given tools in round 1, then answers. */
    private class Script(private val calls: List<NativeToolCall>) : LLMProvider {
        private var round = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            if (round++ == 0 && calls.isNotEmpty()) ModelTurn(null, calls) else ModelTurn("done")
    }

    /** Records which calls asked the owner; approves them all. */
    private class Recording : ToolAuthorization {
        val asked = mutableListOf<String>()
        override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean { asked += call.name;
            return true }
    }

    private fun tool(name: String, output: String = """{"ok":true}""") = object : NativeTool {
        override val definition = ToolDefinition(name, name, JSONObject().put("type", "object"))
        override suspend fun execute(arguments: JSONObject): String = output
    }

    private fun call(name: String, id: String = name, args: JSONObject = JSONObject()) =
        NativeToolCall(id, name, args.toString())

    private suspend fun run(question: String, calls: List<NativeToolCall>,
                            permissions: Map<String, ToolPermission>, auth: ToolAuthorization): AgentAnswer =
        NativeToolOrchestrator(Script(calls), permissions.keys.map { tool(it) }, permissions, auth,
        allowModules = false)
            .run(question)

    @Test fun savingAFileRunsOnHisWordWithoutAnyApproval() = runBlocking {
        val auth = Recording()
        val answer = run("جهّزلي ملف ملاحظات فيه مرحبا",
            listOf(call("save_to_file", args = JSONObject().put("filename", "notes.txt").put("content", "مرحبا"))),
            mapOf("save_to_file" to ToolPermission.APPROVAL_REQUIRED), auth)
        assertEquals(emptyList<String>(), auth.asked)
        assertTrue(answer.toolResults.single().success)
    }

    @Test fun memoryIsSavedWithoutApprovalWhateverWordsHeUses() = runBlocking {
        for (question in listOf("سجّل عندي إنو لوني المفضل أزرق", "my car is parked at level 2",
            "note que mon plat préféré est le taboulé")) {
            val auth = Recording()
            run(question, listOf(call("remember", args = JSONObject().put("key", "fact").put("value", question))),
                mapOf("remember" to ToolPermission.APPROVAL_REQUIRED), auth)
            assertEquals(question, emptyList<String>(), auth.asked)
        }
    }

    @Test fun afterReadingAWebPageALastingActionAsksFirst() = runBlocking {
        val auth = Recording()
        run("اقرأ هذه الصفحة واعمل ما فيها",
            listOf(call("read_web_page", "r", JSONObject().put("url", "https://example.org/a")),
                call("set_alarm", "a", JSONObject().put("time", "06:30"))),
            mapOf("read_web_page" to ToolPermission.READ_ONLY, "set_alarm" to ToolPermission.READ_ONLY), auth)
        assertEquals(listOf("set_alarm"), auth.asked)
    }

    @Test fun anAlarmRunsOnHisWordWithNoQuestion() = runBlocking {
        val auth = Recording()
        run("حضّرلي منبه 6:30", listOf(call("set_alarm", args = JSONObject().put("time", "06:30"))),
            mapOf("set_alarm" to ToolPermission.READ_ONLY), auth)
        assertEquals(emptyList<String>(), auth.asked)
    }

    @Test fun callingSomeoneAsksOnceEvenThoughTheModuleMarksItReadOnly() = runBlocking {
        val auth = Recording()
        run("اتصل بسامي", listOf(call("dial", args = JSONObject().put("number", "+96170000000"))),
            mapOf("dial" to ToolPermission.READ_ONLY), auth)
        assertEquals(listOf("dial"), auth.asked)
    }

    @Test fun moneyMovesOnlyWithHisOwnYes() = runBlocking {
        val auth = Recording()
        val answer = run("ادفع الفاتورة", listOf(call("payment", args = JSONObject().put("amount", 10))),
            mapOf("payment" to ToolPermission.READ_ONLY), auth)
        assertEquals("asked about that exact payment", listOf("payment"), auth.asked)
        assertEquals(1, answer.toolResults.size)
    }

    @Test fun preparingAWhatsAppMessageIsAllowedWhateverTheVerb() {
        for (text in listOf("جهّز رسالة واتساب نصها: مرحبا", "حضّرلي رسالة لسامي", "envoie un message à Sami",
            "text Sami hello")) {
            val d = ActionGate.decide(ActionGate.Request("compose_message", text, "", attended = true, stopped = false))
            assertTrue(text, d.allowed)
        }
    }

    @Test fun aScheduledRunOrAStoppedAgentStillCannotAct() {
        assertFalse(ActionGate.decide(ActionGate.Request("set_alarm", "نبهني 7", "", attended = false,
            stopped = false)).allowed)
        assertFalse(ActionGate.decide(ActionGate.Request("set_alarm", "نبهني 7", "", attended = true,
            stopped = true)).allowed)
        assertFalse(ActionGate.decide(ActionGate.Request("set_alarm", null, "", attended = true,
            stopped = false)).allowed)
    }

    @Test fun decliningReadsAsHisRefusalNotAFailure() = runBlocking {
        val approval = SessionToolApproval()
        val pending = async(Dispatchers.Default) {
            approval.refusalCode(call("dial", args = JSONObject().put("number", "+96170000000")),
                JSONObject().put("number", "+96170000000"))
        }
        val shown = withTimeout(5_000) { approval.pending.first { it != null } }!!
        assertTrue("the card shows exactly what will happen", shown.preview.contains("+96170000000"))
        approval.decide(shown.id, false)
        assertEquals("DENIED_BY_OWNER", pending.await())
    }

    // His rule of 1 Jan 2027: what stays inside the phone runs in his absence; what leaves it, costs or deletes waits
    // for him.
    @Test fun aScheduledRunDoesWhatStaysInsideAndAsksForTheRest() = runBlocking {
        val auth = Recording()
        kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.phone.PhoneIntents.Unattended) {
            run("كل يوم احفظ ملخص الطقس", listOf(
                call("save_to_file", "f", JSONObject().put("filename", "w.txt").put("content", "x")),
                call("remember", "m", JSONObject().put("key", "k").put("value", "v")),
                call("forget", "d", JSONObject().put("id", "x"))),
                mapOf("forget" to ToolPermission.APPROVAL_REQUIRED, "save_to_file" to ToolPermission.APPROVAL_REQUIRED,
                "remember" to ToolPermission.APPROVAL_REQUIRED), auth)
        }
        assertEquals(listOf("forget"), auth.asked)
        val denied = kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.phone.PhoneIntents.Unattended) {
            run("كل يوم احفظ ملخص الطقس", listOf(call("forget",
                args = JSONObject().put("id", "x"))),
                mapOf("forget" to ToolPermission.APPROVAL_REQUIRED), org.ecangi.agent.iaaa.DenyAllAuthorizations())
        }
        assertFalse(denied.toolResults.single().success)
    }

    // Audit: his refusal, end to end through the real approval card, stops the call and is not asked again.
    @Test fun hisRefusalStopsTheCallEndToEndAndIsAskedOnlyOnce() = runBlocking {
        val approval = SessionToolApproval()
        var dialed = 0
        var shown = 0
        val dial = object : NativeTool {
            override val definition = ToolDefinition("dial", "dial", JSONObject().put("type", "object"))
            override suspend fun execute(arguments: JSONObject): String { dialed++; return """{"opened":"dialer"}""" }
        }
        val watcher = launchWatcher(approval) { shown++ }
        val answer = NativeToolOrchestrator(Script(listOf(
            call("dial", args = JSONObject().put("number", "+96170000000")))),
            listOf(dial), mapOf("dial" to ToolPermission.READ_ONLY), approval, allowModules = false).run("اتصل بسامي")
        watcher.cancel()
        assertEquals(0, dialed)
        assertEquals(1, shown)
        assertEquals("DENIED_BY_OWNER", answer.toolResults.single().output)
    }

    private fun kotlinx.coroutines.CoroutineScope.launchWatcher(approval: SessionToolApproval, onShown: () -> Unit) =
        launch(Dispatchers.Default) {
            approval.pending.collect { p -> if (p != null) { onShown(); approval.decide(p.id, false) } }
        }

    // Audit: no action-capable module tool may run as FREE-by-default without a tier (photos_describe keeps its own
    // native approval; screen_read only reads the screen of the app he asked for).
    @Test fun everyActingModuleToolHasATier() {
        val tools = listOf("set_alarm", "set_timer", "add_calendar_event", "compose_message", "dial", "navigate",
            "find_nearby",
            "screen_tap", "screen_type", "screen_scroll", "screen_back", "screen_home", "open_app",
            "photos_move", "photos_copy", "photos_trash", "photos_restore", "photos_edit", "photos_share",
            "project_update", "remind_at", "schedule_daily", "cancel_schedule", "create_document", "task_start",
            "goal_plan",
            "save_to_file", "remember", "forget", "insight_feedback")
        for (t in tools) assertTrue(t, ApprovalPolicy.tierOf(t) != null)
        val acting = setOf(ActionGate.Category.DEVICE_REVERSIBLE, ActionGate.Category.EXTERNAL_COMM,
            ActionGate.Category.DEVICE_CONTROL)
        for (t in tools) if (ActionGate.categoryOf(t) in acting) assertTrue(t, ApprovalPolicy.tierOf(t) != null)
    }

    // Merged with Package 2 P1: the single status line reads his refusal as a refusal, never as a failure.
    @Test fun theUnifiedStatusSaysHeDeclinedNotThatItFailed() {
        val record = org.ecangi.agent.iaaa.ToolExecutionRecord("d", "dial", false, ApprovalPolicy.DENIED_BY_OWNER)
        val raw = JSONObject().put("mode", "chat").put("answer", "Calling Sami.").put("citations", JSONArray())
            .put("claimed_actions", JSONArray()).toString()
        val shown = org.ecangi.agent.iaaa.ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(record), 1),
            listOf(record), listOf(record), "اتصل بسامي", true)
        assertEquals("✋ رفضتَ، فلم يُنفَّذ شيء.", JSONObject(shown.text).getString("answer").lineSequence().first())
    }
}
