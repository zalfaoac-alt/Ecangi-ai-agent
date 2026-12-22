package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.access
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.option
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.pick
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OrchestraPlanTest {
    private val plan = OrchestraPlan()
    private fun app(slug: String, origin: String = slug) = option("composio:$slug", slug, access = access(origin))

    private fun ends(slug: String, output: String, ok: Boolean = false) = plan.settle(ToolOutcome.of(
        NativeToolCall("1", "composio_execute", JSONObject().put("tool_slug", slug).toString()),
        ToolExecutionRecord("1", "composio_execute", ok, output))!!)
    private fun safeFail(slug: String) =
        ends(slug, """{"error":{"code":"PROVIDER"},"effect_proof":"NOT_DISPATCHED"}""")
    private fun row(vararg slugs: String) = slugs.map { pick(app(it)) }

    @Test fun refsPointAtTheProposedOptionsOnly() {
        plan.remember(listOf("a", "b"), listOf(row("X"), row("Y", "Z")))
        assertEquals("Z", plan.option("2.2")!!.title)
        listOf("", "2", "0.1", "2.9", "a.b", "1.1.1", "-1.1").forEach { assertNull(it, plan.option(it)) }
    }

    @Test fun aSafeFailureNamesAnotherOriginFirstAndNeverTheSameToolTwice() {
        plan.remember(listOf("a"), listOf(listOf(pick(app("A1", "a")), pick(app("A2", "a")), pick(app("B1", "b")),
            pick(option("lead:x", "x", access = access("x", readiness = Readiness.LEAD_ONLY))))))
        assertEquals("next_option" to "1.3", safeFail("A1")!!.let { it.first to it.second.getString("ref") })
        assertEquals("1.2", safeFail("B1")!!.second.getString("ref"))
        assertNull("an unknown server is never a replacement", safeFail("A2"))
    }

    @Test fun aToolSharedByTwoStepsIsReplacedOnlyInTheStepItWasOpenedFor() {
        val picks = listOf(row("SAME", "ONE"), row("SAME", "TWO"))
        plan.remember(listOf("a", "b"), picks)
        assertNull("not known which step: nothing is guessed", safeFail("SAME"))
        val chosen = OrchestraPlan().also { it.remember(listOf("a", "b"), picks); assertNotNull(it.option("2.1")) }
        val outcome = ToolOutcome.of(NativeToolCall("1", "composio_execute", """{"tool_slug":"SAME"}"""),
            ToolExecutionRecord("1", "composio_execute", false,
                """{"error":{"code":"PROVIDER"},"effect_proof":"NOT_DISPATCHED"}"""))!!
        assertEquals("TWO", chosen.settle(outcome)!!.second.getJSONObject("call").getString("tool"))
    }

    @Test fun afterARefusalAnUnknownOutcomeOrASuccessTheStepIsOver() {
        mapOf("DENIED_BY_OWNER" to false, """{"result_type":"OUTCOME_UNKNOWN","error":{"code":"NETWORK"}}""" to false,
            """{"success":true}""" to true).forEach { (output, ok) ->
            val fresh = OrchestraPlan()
            fresh.remember(listOf("a"), listOf(row("A", "B", "C")))
            fun end(slug: String, text: String, good: Boolean) = fresh.settle(ToolOutcome.of(NativeToolCall("1",
                "composio_execute", JSONObject().put("tool_slug", slug).toString()),
                ToolExecutionRecord("1", "composio_execute", good, text))!!)
            assertNull(end("A", output, ok))
            assertNull(output, end("B", """{"error":{"code":"PROVIDER"},"effect_proof":"NOT_DISPATCHED"}""", false))
        }
    }

    @Test fun aNewSearchDoesNotForgetHowAStepEnded() {
        plan.remember(listOf("Create a note"), listOf(row("A", "B")))
        ends("A", "DENIED_BY_OWNER")
        plan.remember(listOf("create a note"), listOf(row("C", "D")))
        assertNull("the same need stays closed", safeFail("C"))
        plan.remember(listOf("write it down"), listOf(row("A", "E", "F")))
        assertNull("other words with the refused tool stay closed too", safeFail("E"))
        plan.remember(listOf("translate text"), listOf(row("G", "H")))
        assertEquals("another task is free", "1.2", safeFail("G")!!.second.getString("ref"))
    }

    @Test fun correctableInputKeepsTheStepOpen() {
        plan.remember(listOf("a"), listOf(row("A", "B")))
        assertNull(ends("A", """{"error":{"code":"INVALID_ARGUMENT"}}"""))
        assertEquals("1.2", safeFail("A")!!.second.getString("ref"))
    }

    @Test fun aToolThatIsOnlyPossibleIsNamedAsSuchAndOneThatBreaksTheChainIsNotNamed() {
        plan.remember(listOf("a"), listOf(listOf(pick(app("A")), pick(app("MAYBE"), confirmed = false))))
        val (field, next) = safeFail("A")!!
        assertEquals("unconfirmed_option", field); assertEquals(true, next.getString("note").contains("NOT confirmed"))
        plan.remember(listOf("b"), listOf(listOf(pick(app("R")), pick(app("UNREADABLE"), serves = false))))
        assertNull(safeFail("R"))
    }

    @Test fun anotherContractOfTheSameToolIsAnotherTool() {
        fun remote(contract: String) = ToolOption("mcp:s/t", "t", "", access("s"), ToolInput(JSONObject().put("tool",
            "mcp_act").put("arguments", JSONObject().put("contract", contract))))
        plan.remember(listOf("a"), listOf(listOf(pick(remote("c1")), pick(app("B")))))
        fun end(contract: String) = plan.settle(ToolOutcome.of(NativeToolCall("1", "mcp_act", JSONObject()
            .put("server", "s").put("tool", "t").put("contract", contract).toString()), ToolExecutionRecord("1",
            "mcp_act", false, """{"error_code":"AUTH","effect_proof":"NOT_DISPATCHED"}"""))!!)
        assertNull(end("c2")); assertNotNull(end("c1"))
    }
}
