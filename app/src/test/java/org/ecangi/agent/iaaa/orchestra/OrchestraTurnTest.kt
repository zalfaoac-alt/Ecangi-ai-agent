package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.access
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.option
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class OrchestraTurnTest {
    private val seen = OrchestraFixtures.experience()
    private val turn = OrchestraTurn().apply {
        remember(listOf(listOf(option("composio:OTHER", "OTHER")),
            listOf(option("composio:A_ONE", "A_ONE", access = access("a")),
                option("composio:A_TWO", "A_TWO", access = access("a")),
                option("composio:B_ONE", "B_ONE", access = access("b")),
                option("lead:x", "x", access = access("x", readiness = Readiness.LEAD_ONLY)))))
    }

    private fun fail(slug: String, type: String = "blocked"): JSONObject {
        val call = NativeToolCall("1", "composio_execute", JSONObject().put("tool_slug", slug).toString())
        val output = """{"success":false,"error":{"code":"PROVIDER"},"result_type":"$type"}"""
        return JSONObject(turn.observe(call, ToolExecutionRecord("1", call.name, false, output), 5, seen).output)
    }

    @Test fun refsPointAtTheProposedOptionsOnly() {
        assertEquals("A_TWO", turn.option("2.2")!!.title)
        listOf("", "2", "0.1", "2.9", "a.b", "1.1.1", "-1.1").forEach { assertNull(it, turn.option(it)) }
    }

    @Test fun aSafeFailureNamesAnotherOriginFirstAndNeverTheSameToolTwice() {
        val first = fail("A_ONE").getJSONObject("next_option")
        assertEquals("2.3", first.getString("ref"))
        assertEquals("B_ONE", first.getJSONObject("call").getString("tool"))
        assertEquals("2.2", fail("B_ONE").getJSONObject("next_option").getString("ref"))
        assertFalse("an unknown server is never a replacement", fail("A_TWO").has("next_option"))
    }

    @Test fun anUncertainOutcomeOffersNothing() {
        assertFalse(fail("A_ONE", "OUTCOME_UNKNOWN").has("next_option"))
    }

    @Test fun toolsOutsideThePlanAreLearnedFromButNotReplaced() {
        assertFalse(fail("ELSE").has("next_option"))
        assertEquals(1, seen.of("composio:ELSE")!!.bad)
    }

    @Test fun aSuccessIsReturnedUntouched() {
        val call = NativeToolCall("1", "composio_execute", """{"tool_slug":"A_ONE"}""")
        val record = ToolExecutionRecord("1", call.name, true, """{"success":true}""")
        assertSame(record, turn.observe(call, record, 7, seen))
        assertEquals(7, seen.of("composio:A_ONE")!!.millis)
    }
}
