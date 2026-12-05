package org.ecangi.agent.iaaa.understanding

import org.ecangi.agent.iaaa.understanding.RequestPlan.Decision
import org.ecangi.agent.iaaa.understanding.RequestPlan.Intent
import org.ecangi.agent.iaaa.understanding.RequestPlan.Scope
import org.ecangi.agent.iaaa.understanding.RequestPlan.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainstormIntegrationTest {
    private fun plan(vararg constraints: RequestPlan.Constraint) = RequestPlan(
        Decision.PLAN, Scope.WEB, listOf(Step(Intent.BRAINSTORM, "new angles for my shop")),
        constraints = constraints.toList(), fromModel = true)

    @Test fun aBrainstormGoalNeedsTheInsightToolAndTheWeb() {
        val p = plan()
        assertEquals(listOf("creative_insight"), p.tools)
        assertTrue(p.wantsWeb)
    }

    @Test fun aNoWebLimitRemovesTheInsightTool() {
        val p = plan(RequestPlan.Constraint.NO_WEB)
        assertFalse(p.tools.contains("creative_insight"))
        assertTrue(RequestUnderstanding.toolOffered(p, "creative_insight").not())
    }

    @Test fun theInsightToolIsOfferedForAnAllowedBrainstorm() {
        assertTrue(RequestUnderstanding.toolOffered(plan(), "creative_insight"))
    }

    @Test fun theIntentIsNotLostWhenTheGuardRuns() {
        val guarded = PlanGuard.apply(plan(), "ask")
        assertTrue(guarded.steps.any { it.intent == Intent.BRAINSTORM })
    }
}
