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

    @Test fun theAttachmentNameIsReadFromTheAttachmentBlock() {
        val prompt = ActionPolicy.ownerBlock("line one\nline two") + "Document: report.pdf\nExtracted document text: …"
        assertEquals("report.pdf", RequestUnderstanding.attachmentName(prompt))
        assertNull(RequestUnderstanding.attachmentName("Document: x.pdf"))
    }
}
