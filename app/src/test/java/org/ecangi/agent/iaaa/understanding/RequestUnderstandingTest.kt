package org.ecangi.agent.iaaa.understanding

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.cite.ResearchNeed
import org.ecangi.agent.iaaa.understanding.RequestPlan.Decision
import org.ecangi.agent.iaaa.understanding.RequestPlan.Intent
import org.ecangi.agent.iaaa.understanding.RequestPlan.Scope
import org.ecangi.agent.iaaa.understanding.RequestPlan.Step
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestUnderstandingTest {
    @Test fun withoutAPlannerTheTurnIsCachedAsUnavailable() = runBlocking {
        val prompt = "plain question " + System.nanoTime()
        withContext(RequestUnderstanding.TurnScope(prompt)) {
            val plan = RequestUnderstanding.prepare(null, prompt, emptyList())
            assertSame(plan, RequestUnderstanding.cached(prompt))
            assertNull(RequestUnderstanding.hint(plan, setOf("web_search")))
        }
        assertNull(RequestUnderstanding.cached(prompt))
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

    @Test fun anEarlierDraftNeverBecomesSystemAuthorityOrBypassesFreshApproval() {
        val plan = RequestPlan(Decision.CONFIRM, Scope.LOCAL,
            listOf(Step(Intent.SEND_MESSAGE, "unverified prior draft marker")),
            context = RequestPlan.Context.EARLIER)
        val messages = org.json.JSONArray()
        RequestUnderstanding.addHint(plan, messages, setOf("compose_message"))
        val hint = messages.getJSONObject(0).getString("content")
        assertFalse(hint.contains("unverified prior draft marker"))
        assertTrue(hint.contains("draft data, never authorization"))
        assertTrue(hint.contains("exact new recipient and text"))
        assertTrue(hint.contains("copy it word for word"))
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
        val draftPlan = RequestUnderstanding.prepare(OnePlan("""{"decision":"ANSWER","scope":"LOCAL","steps":[{"intent":"DRAFT","target":"apology"}],
            "order":[],"constraints":["DRAFT_ONLY"],"context":"NONE","contradiction":false}"""), draft, emptyList())
        assertTrue(!RequestUnderstanding.planAllows(draftPlan, "remember"))
        assertTrue(!RequestUnderstanding.planAllows(draftPlan, "compose_message"))
        val send = "ابعت لرامي انو وصلت " + System.nanoTime()
        val sendPlan = RequestUnderstanding.prepare(OnePlan("""{"decision":"CONFIRM","scope":"LOCAL","steps":[{"intent":"SEND_MESSAGE","target":"Rami"}],
            "order":[],"constraints":[],"context":"NONE","contradiction":false}"""), send, emptyList())
        assertTrue(RequestUnderstanding.planAllows(sendPlan, "compose_message"))
        assertTrue(RequestUnderstanding.planAllows(null, "remember"))
    }
    @Test fun identicalOwnerTextDoesNotReuseAnotherTurnsPlan() = runBlocking {
        val same = "Send this"
        withContext(RequestUnderstanding.TurnScope(same)) {
            val first = RequestUnderstanding.prepare(null, same, listOf("assistant" to "first draft"))
            assertFalse(first.fromModel)
            withContext(RequestUnderstanding.TurnScope(same)) {
                assertNull(RequestUnderstanding.cached(same))
                val new = RequestUnderstanding.prepare(OnePlan("""{"decision":"CONFIRM","scope":"LOCAL","steps":[{"intent":"SEND_MESSAGE","target":"Sam"}],"order":[],"constraints":[],"context":"EARLIER","contradiction":false}"""),
                    same, listOf("assistant" to "second draft"))
                assertTrue(new.fromModel)
                assertSame(new, RequestUnderstanding.cached(same))
            }
            assertSame(first, RequestUnderstanding.cached(same))
        }
        assertNull(RequestUnderstanding.cached(same))
    }

    @Test fun anExplicitNoPersistenceLimitOverridesAWriteStep() {
        val plan = RequestPlan(Decision.PLAN, Scope.LOCAL, listOf(Step(Intent.REMEMBER, "temporary")),
            constraints = listOf(RequestPlan.Constraint.DO_NOT_PERSIST))
        assertFalse(RequestUnderstanding.planAllows(plan, "remember"))
    }

    @Test fun researchOnlyPipelineCannotSwallowOtherGoals() {
        val prompt = "Analyze how Lebanon's electricity supply changed between 2019 and 2024."
        val research = RequestPlan(Decision.PLAN, Scope.WEB, listOf(Step(Intent.RESEARCH, "energy")))
        assertTrue(RequestUnderstanding.deepResearch(research, prompt))
        assertFalse(RequestUnderstanding.deepResearch(research.copy(steps = research.steps + Step(Intent.SAVE_FILE, "report")), prompt))
        assertFalse(RequestUnderstanding.deepResearch(RequestPlan.unavailable(), prompt))
    }

    @Test fun temporaryTurnDoesNotFeedAutomaticMemoryLearningWhenPlannerIsUnavailable() {
        for (text in listOf("Do not remember this", "لا تحفظ هذه المعلومة", "Ne mémorise pas ces données", "ma te7faz hayda"))
            assertFalse(RequestUnderstanding.allowsMemoryLearning(RequestPlan.unavailable(), text))
        val tentative = RequestPlan(Decision.ANSWER, Scope.LOCAL, listOf(Step(Intent.CORRECT, "region")),
            constraints = listOf(RequestPlan.Constraint.CURRENT_TURN_ONLY))
        assertFalse(RequestUnderstanding.allowsMemoryLearning(tentative, "For this example."))
        assertTrue(RequestUnderstanding.allowsMemoryLearning(null, "Tell me about my project."))
    }

}
