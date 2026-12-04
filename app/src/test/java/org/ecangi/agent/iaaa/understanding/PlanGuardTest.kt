package org.ecangi.agent.iaaa.understanding

import org.ecangi.agent.iaaa.understanding.RequestPlan.Authorization
import org.ecangi.agent.iaaa.understanding.RequestPlan.Constraint
import org.ecangi.agent.iaaa.understanding.RequestPlan.Decision
import org.ecangi.agent.iaaa.understanding.RequestPlan.Intent
import org.ecangi.agent.iaaa.understanding.RequestPlan.Scope
import org.ecangi.agent.iaaa.understanding.RequestPlan.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanGuardTest {
    private fun send(vararg c: Constraint) = RequestPlan(Decision.CONFIRM, Scope.LOCAL,
        listOf(Step(Intent.DRAFT, "note"), Step(Intent.SEND_MESSAGE, "Rami")), listOf(0 to 1), c.toList())

    @Test fun anOutwardStepNeedsHisOwnWordsInThisMessage() {
        val asked = PlanGuard.apply(send(), "ابعت لرامي رسالة انو الاجتماع تأجل")
        assertEquals(Decision.CONFIRM, asked.decision)
        assertEquals(Authorization.REQUIRE_APPROVAL, asked.authorization)
        val vague = PlanGuard.apply(send(), "إيه تمام")
        assertEquals(Authorization.NO_EXTERNAL_EXECUTION, vague.authorization)
        assertTrue(vague.steps.none { it.intent.outward })
    }

    @Test fun sendAndDoNotSendInOneMessageAsksFirst() {
        val plan = PlanGuard.apply(send(), "Send the note to Rami. Don't send it.")
        assertEquals(Decision.CLARIFY, plan.decision)
        assertEquals(Authorization.NO_EXTERNAL_EXECUTION, plan.authorization)
    }

    @Test fun aDraftOnlyLimitKeepsTheDraftAndDropsTheSending() {
        val plan = PlanGuard.apply(send(Constraint.DRAFT_ONLY), "ابعت لرامي رسالة")
        assertEquals(Decision.ANSWER, plan.decision)
        assertEquals(listOf(Intent.DRAFT), plan.steps.map { it.intent })
        assertTrue(plan.order.isEmpty())
    }

    @Test fun noWebRemovesResearchAndTheWebScope() {
        val plan = PlanGuard.apply(RequestPlan(Decision.PLAN, Scope.WEB, listOf(Step(Intent.RESEARCH, "x"),
            Step(Intent.EXPLAIN, "x")), constraints = listOf(Constraint.NO_WEB)), "explain without searching")
        assertEquals(Scope.LOCAL, plan.scope)
        assertEquals(Decision.ANSWER, plan.decision)
    }

    @Test fun aPlanWithoutTheModelIsLeftAlone() {
        assertEquals(RequestPlan.unavailable(), PlanGuard.apply(RequestPlan.unavailable(), "anything"))
    }

    @Test fun protectiveLimitsFollowFromWhatTheGuardEnforces() {
        val pending = PlanGuard.apply(send(), "ابعت لرامي رسالة انو الاجتماع تأجل")
        assertTrue(Constraint.NO_SEND_YET in pending.constraints)
        val refused = PlanGuard.apply(RequestPlan(Decision.ANSWER, Scope.LOCAL, listOf(Step(Intent.DRAFT, "note"))),
            "اكتب مسودة رسالة للمهندس ولا ترسلها")
        assertTrue(Constraint.NO_EXTERNAL_ACTION in refused.constraints)
        val file = PlanGuard.apply(RequestPlan(Decision.PLAN, Scope.ATTACHMENT, listOf(Step(Intent.READ_FILE, "a.pdf"))), "summarize it")
        assertTrue(file.constraints.containsAll(listOf(Constraint.NO_WEB, Constraint.NO_EXTERNAL_ACTION, Constraint.ATTACHMENT_IS_DATA)))
    }

    @Test fun sendAfterMyApprovalIsAnApprovalRequestNotARefusal() {
        val plan = PlanGuard.apply(send(Constraint.NO_SEND_YET), "Rédige une réponse, puis demande-moi l'accord avant de l'envoyer.")
        assertEquals(Decision.CONFIRM, plan.decision)
        assertEquals(Authorization.REQUIRE_APPROVAL, plan.authorization)
    }

    @Test fun takingSomethingOutOfTheReadFileIsThatReadingGoal() {
        val plan = PlanGuard.apply(RequestPlan(Decision.PLAN, Scope.ATTACHMENT, listOf(Step(Intent.READ_FILE, "notes.txt"),
            Step(Intent.EXTRACT, "appointments"), Step(Intent.FORMAT, "nearest first")), listOf(0 to 1, 1 to 2)), "read, extract, sort")
        assertEquals(listOf(Intent.READ_FILE, Intent.FORMAT), plan.steps.map { it.intent })
        assertEquals("notes.txt: appointments", plan.steps[0].target)
        assertEquals(listOf(0 to 1), plan.order)
        val noFile = PlanGuard.apply(RequestPlan(Decision.ANSWER, Scope.LOCAL, listOf(Step(Intent.EXTRACT, "attendance"))), "the number in this line")
        assertEquals(listOf(Intent.EXTRACT), noFile.steps.map { it.intent })
    }

    @Test fun anExcludedFileIsNeverOfferedBack() {
        val offered = RequestPlan(Decision.CLARIFY, Scope.LOCAL, listOf(Step(Intent.CLARIFY, "file")),
            constraints = listOf(Constraint.IGNORE_ATTACHMENT), clarifyQuestion = "Or should I summarize the budget part of the annual report?")
        val plan = PlanGuard.apply(offered, "Summarize the attached budget, not the annual report.")
        assertEquals("The attached file is not the one you asked for. Please send me the right file.", plan.clarifyQuestion)
        assertTrue(PlanGuard.wrongFileQuestion("لخّص الميزانية مش التقرير").startsWith("الملف المرفق"))
        assertTrue(PlanGuard.wrongFileQuestion("Résume le budget joint").startsWith("Le fichier"))
    }

    @Test fun aScopeCorrectionWithoutAnOutputStaysAnAnswerAndSavesNothing() {
        val plan = RequestPlan(Decision.ANSWER, Scope.LOCAL, listOf(Step(Intent.CORRECT, "report_region: new region, this report only")),
            emptyList(), listOf(Constraint.CURRENT_TURN_ONLY, Constraint.DO_NOT_PERSIST), RequestPlan.Context.SAVED, contradiction = true,
            fromModel = true)
        val guarded = PlanGuard.apply(plan, "لا تستخدم المحافظة التي ذكرتها قديماً")
        assertEquals(Decision.ANSWER, guarded.decision)
        assertTrue(guarded.steps.none { it.intent == Intent.CLARIFY })
        assertEquals(false, RequestUnderstanding.planAllows(guarded, "remember"))
    }
}
