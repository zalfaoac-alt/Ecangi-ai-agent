package org.ecangi.agent.iaaa.understanding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestPlanTest {
    private val good = """{"decision":"PLAN","scope":"WEB","steps":[{"intent":"RESEARCH","target":"price"},
        {"intent":"CALCULATE","target":"total"}],"order":[[0,1]],"constraints":["OFFICIAL_SOURCES_ONLY"],
        "context":"NONE","contradiction":false}"""

    @Test fun aWellFormedPlanIsReadWithEveryGoalAndItsOrder() {
        val plan = RequestPlan.parse(good)!!
        assertEquals(2, plan.steps.size)
        assertEquals(listOf(0 to 1), plan.order)
        assertEquals(listOf("web_search", "read_web_page", "arithmetic"), plan.tools)
        assertTrue(plan.wantsWeb)
    }

    @Test fun unknownValuesOrBrokenOrderAreRejectedNotGuessed() {
        assertNull(RequestPlan.parse(good.replace("RESEARCH", "HACK")))
        assertNull(RequestPlan.parse(good.replace("[[0,1]]", "[[1,0]]")))
        assertNull(RequestPlan.parse(good.replace("OFFICIAL_SOURCES_ONLY", "made_up")))
        assertNull(RequestPlan.parse("not json"))
        assertNull(RequestPlan.parse(good.replace(""""steps":[""", """"steps":[] ,"x":[""")))
    }

    @Test fun theModelCannotGrantApproval() {
        val plan = RequestPlan.parse(good.replace("\"decision\"", "\"authorization\":\"REQUIRE_APPROVAL\",\"decision\""))!!
        assertEquals(RequestPlan.Authorization.NO_EXTERNAL_EXECUTION, plan.authorization)
    }

    @Test fun theSchemaListsOnlyTheClosedVocabularies() {
        val s = RequestPlan.schema().toString()
        assertTrue("SEND_MESSAGE" in s && "DRAFT_ONLY" in s)
        assertFalse("authorization" in s)
    }

    @Test fun aToolHeRuledOutIsNeverSuggested() {
        val plan = RequestPlan(RequestPlan.Decision.ANSWER, RequestPlan.Scope.LOCAL,
            listOf(RequestPlan.Step(RequestPlan.Intent.CALCULATE, "8×7")), constraints = listOf(RequestPlan.Constraint.NO_CALCULATOR))
        assertTrue(plan.tools.isEmpty())
        assertEquals(listOf("open_app"), RequestPlan(RequestPlan.Decision.PLAN, RequestPlan.Scope.LOCAL,
            listOf(RequestPlan.Step(RequestPlan.Intent.OPEN_APP, "Notes"))).tools)
    }

    @Test fun thePlannerMustNameARealGoal() {
        assertNull(RequestPlan.parse(good.replace("\"CALCULATE\"", "\"OTHER\"")))
        assertFalse("\"OTHER\"" in RequestPlan.schema().toString())
    }
}
