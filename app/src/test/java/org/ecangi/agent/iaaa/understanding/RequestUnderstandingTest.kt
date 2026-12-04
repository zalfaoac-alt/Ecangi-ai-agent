package org.ecangi.agent.iaaa.understanding

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.cite.ResearchNeed
import org.ecangi.agent.iaaa.understanding.RequestPlan.Decision
import org.ecangi.agent.iaaa.understanding.RequestPlan.Intent
import org.ecangi.agent.iaaa.understanding.RequestPlan.Scope
import org.ecangi.agent.iaaa.understanding.RequestPlan.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestUnderstandingTest {
    @Test fun withoutAPlannerTheTurnIsCachedAsUnavailable() = runBlocking {
        val prompt = "plain question " + System.nanoTime()
        val plan = RequestUnderstanding.prepare(null, prompt, emptyList())
        assertSame(plan, RequestUnderstanding.cached(prompt))
        assertNull(RequestUnderstanding.hint(plan, setOf("web_search")))
    }

    @Test fun theRouteFollowsTheModelPlan() {
        val research = RequestPlan(Decision.PLAN, Scope.WEB, listOf(Step(Intent.RESEARCH, "x")))
        assertEquals(ResearchNeed.Route.RESEARCH_STRONG, RequestUnderstanding.route(research, "q", "q", false, EvidenceScope.DEFAULT))
        val ask = RequestPlan(Decision.CLARIFY, Scope.LOCAL, listOf(Step(Intent.CLARIFY, "x")))
        assertEquals(ResearchNeed.Route.CLARIFY, RequestUnderstanding.route(ask, "q", "q", false, EvidenceScope.DEFAULT))
        val draft = RequestPlan(Decision.ANSWER, Scope.LOCAL, listOf(Step(Intent.DRAFT, "x")))
        assertEquals(ResearchNeed.Route.CHAT, RequestUnderstanding.route(draft, "q", "q", false, EvidenceScope.DEFAULT))
    }

    @Test fun theHintNamesEveryGoalAndNeverGrantsSending() {
        val plan = RequestPlan(Decision.PLAN, Scope.LOCAL, listOf(Step(Intent.SET_ALARM, "6:00"), Step(Intent.SET_REMINDER, "mum")))
        val hint = RequestUnderstanding.hint(plan, setOf("set_alarm", "remind_at"))!!
        assertTrue("2 goal" in hint && "do not do so" in hint)
    }

    @Test fun anEarlierApprovedTextIsReusedNotAskedAgain() {
        val plan = RequestPlan(Decision.CONFIRM, Scope.LOCAL, listOf(Step(Intent.SEND_MESSAGE, "Sam")),
            context = RequestPlan.Context.EARLIER)
        val hint = RequestUnderstanding.hint(plan, setOf("compose_message"))!!
        assertTrue("word for word" in hint && "tool result confirms" in hint)
    }

    @Test fun theQuotedApprovedTextIsFoundInEarlierAssistantTurns() {
        val turns = listOf("user" to "Send Nia the agenda", "assistant" to "Only Nia was approved for the message \u2018Agenda attached\u2019.")
        assertEquals("Agenda attached", RequestUnderstanding.quotedEarlierText(turns))
        val plan = RequestPlan(Decision.CONFIRM, Scope.LOCAL, listOf(Step(Intent.SEND_MESSAGE, "Sam")), context = RequestPlan.Context.EARLIER)
        assertTrue("Agenda attached" in RequestUnderstanding.hint(plan, setOf("compose_message"), "Agenda attached")!!)
    }

    @Test fun theAttachmentNameIsReadFromTheAttachmentBlock() {
        val prompt = ActionPolicy.ownerBlock("line one\nline two") + "Document: report.pdf\nExtracted document text: …"
        assertEquals("report.pdf", RequestUnderstanding.attachmentName(prompt))
        assertNull(RequestUnderstanding.attachmentName("Document: x.pdf"))
    }

    private class OnePlan(val json: String) : org.ecangi.agent.iaaa.LLMProvider {
        override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray, toolChoice: String) =
            org.ecangi.agent.iaaa.ModelTurn(null, listOf(org.ecangi.agent.iaaa.NativeToolCall("1", RequestPlan.TOOL, json)))
    }

    /** GPT audit point 3 / Fahm effects L01: a consequential tool runs only when the plan for his message has that goal. */
    @Test fun consequentialToolsAreBoundToThePlan() = runBlocking {
        val draft = "اكتب الاعتذار بالفرنسية ولا ترسله " + System.nanoTime()
        RequestUnderstanding.prepare(OnePlan("""{"decision":"ANSWER","scope":"LOCAL","steps":[{"intent":"DRAFT","target":"apology"}],
            "order":[],"constraints":["DRAFT_ONLY"],"context":"NONE","contradiction":false}"""), draft, emptyList())
        assertTrue(!RequestUnderstanding.planAllows(draft, "remember"))
        assertTrue(!RequestUnderstanding.planAllows(draft, "compose_message"))
        val send = "ابعت لرامي انو وصلت " + System.nanoTime()
        RequestUnderstanding.prepare(OnePlan("""{"decision":"CONFIRM","scope":"LOCAL","steps":[{"intent":"SEND_MESSAGE","target":"Rami"}],
            "order":[],"constraints":[],"context":"NONE","contradiction":false}"""), send, emptyList())
        assertTrue(RequestUnderstanding.planAllows(send, "compose_message"))
        assertTrue(RequestUnderstanding.planAllows("no plan was made for this " + System.nanoTime(), "remember"))
    }
}
