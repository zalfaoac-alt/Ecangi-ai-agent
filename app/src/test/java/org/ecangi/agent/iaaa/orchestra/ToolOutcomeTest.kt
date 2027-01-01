package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.orchestra.ToolOutcome.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolOutcomeTest {
    private val app = NativeToolCall("1", "composio_execute", """{"tool_slug":"SHEETS_ADD","arguments":{}}""")
    private fun mcp(tool: String) = NativeToolCall("1", tool, """{"server":"s1","tool":"t","contract":"c"}""")
    private fun of(call: NativeToolCall, output: String, ok: Boolean = false) =
        ToolOutcome.of(call, ToolExecutionRecord("1", call.name, ok, output))!!
    private fun composio(code: String, more: String = "") = of(app,
        """{"success":false,"error":{"code":"$code"},"result_type":"blocked"$more}""")
    private val proof = ""","effect_proof":"NOT_DISPATCHED""""

    @Test fun onlyOutsideToolsAreJudged() {
        val alarm = NativeToolCall("1", "set_alarm", "{}")
        assertNull(ToolOutcome.of(alarm, ToolExecutionRecord("1", "set_alarm", true, "{}")))
        assertEquals("composio:SHEETS_ADD", of(app, "{}", true).key)
        assertEquals("mcp:s1/t", of(mcp("mcp_act"), "{}", true).key)
        assertEquals("c", of(mcp("mcp_act"), "{}", true).contract)
        assertEquals(Verdict.DONE, of(app, "{}", true).verdict)
    }

    @Test fun onlyEaglesOwnProofAllowsAReplacement() {
        assertEquals(Verdict.REPLACEABLE, composio("RATE_LIMIT", proof).verdict)
        assertEquals("a provider's word is not proof", Verdict.FINAL, composio("RATE_LIMIT").verdict)
        assertEquals(Verdict.FINAL, composio("NOT_FOUND", ""","effect_proof":"SERVER_SAYS_SO"""").verdict)
        val lost = """{"error_code":"HTTP_409","native_status":"NOT_SENT_OR_REFUSED"}"""
        assertEquals("an old status alone proves nothing", Verdict.FINAL, of(mcp("mcp_act"), lost).verdict)
    }

    @Test fun aMissingKeyOrConnectionIsNotTheToolsFault() {
        listOf("AUTH", "NETWORK").forEach { assertNull(it, composio(it, proof).good) }
        assertEquals(false, composio("PROVIDER", proof).good)
        val expired = composio("NOT_FOUND", proof + ""","sign_in_ended":"APP_ACCOUNT"""")
        assertNull("an expired account does not blacken the tool", expired.good)
        assertEquals(Verdict.REPLACEABLE, expired.verdict)
    }

    @Test fun theOwnersDecisionIsFinalWhateverTheReceiptClaims() {
        listOf("DENIED_OR_TIMED_OUT", "BUDGET_REACHED", "STOPPED", "STOPPED_OR_REPEAT", "OWNER_MUST_COMPLETE",
            "PERMISSION_DENIED", "RED_TOOL", "FINANCIAL_BLOCKED", "CANCELLED", "SOMETHING_NEW").forEach {
            val r = composio(it, proof)
            assertNull(it, r.good); assertEquals(it, Verdict.FINAL, r.verdict)
        }
        assertEquals(Verdict.FINAL, of(app, "DENIED_BY_OWNER").verdict)
        assertEquals(Verdict.FINAL, of(app, "").verdict)
    }

    @Test fun aMistakeInTheInputKeepsTheStepOpenWithoutAReplacement() {
        listOf("INVALID_ARGUMENT", "INVALID_ARGUMENTS", "NEEDS_APPROVAL", "ACCOUNT_REQUIRED").forEach {
            assertEquals(it, Verdict.CORRECTABLE, composio(it, proof).verdict); assertNull(composio(it, proof).good)
        }
    }
}
