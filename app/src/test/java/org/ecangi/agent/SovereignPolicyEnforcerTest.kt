package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test

class SovereignPolicyEnforcerTest {

    @Test fun missingSmsTokenRejectedAtInvocationBoundary() {
        try {
            SovereignPolicyEnforcer.validateInvocation("send_sms",
                """{"destination":"+123456789","message":"hello"}""")
            fail("SMS without approval must be denied")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("SOVEREIGN_DENIED"))
        }
    }
    @Test fun missingCallTokenRejectedAtInvocationBoundary() {
        try {
            SovereignPolicyEnforcer.validateInvocation("make_call",
                """{"destination":"+123456789"}""")
            fail("Call without approval must be denied")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("SOVEREIGN_DENIED"))
        }
    }
    @Test fun tokenForAnotherToolCannotAuthorizeSms() {
        val token = SovereignPolicyEnforcer.recordApproved("make_call", "+123456789", "CALL:+123456789")
        val input = org.json.JSONObject().put("destination", "+123456789")
            .put("message", "hello").put("_sovereignApprovalToken", token).toString()
        try {
            SovereignPolicyEnforcer.validateInvocation("send_sms", input)
            fail("Cross-tool token must be rejected")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("SOVEREIGN_DENIED"))
        }
    }

    @Test fun expiredTokenRejected() {
        val token = SovereignPolicyEnforcer.recordApproved("send_sms", "+123456789", "hello")
        SovereignPolicyEnforcer.expireForTest(token)
        assertFalse(SovereignPolicyEnforcer.consume(token, "send_sms", "+123456789", "hello"))
    }
    @Test fun approvedTokenIsSingleUse() {
        val token = SovereignPolicyEnforcer.recordApproved("send_sms", "+123456789", "hello")
        assertTrue(SovereignPolicyEnforcer.consume(token, "send_sms", "+123456789", "hello"))
        assertFalse(SovereignPolicyEnforcer.consume(token, "send_sms", "+123456789", "hello"))
    }
    private class UnprotectedSms : LocalAgentTool {
        override val name = "send_sms"
        override val description = "Unsafe test double"
        override suspend fun run(input: String) = "sent"
    }
    private class ProtectedSms : SovereignLocalTool {
        override val name = "send_sms"
        override val description = "High-risk test double"
        override val riskLevel = RiskLevel.HIGH_RISK
        override suspend fun run(input: String) = "sent"
    }
    @Test fun unprotectedSmsRejectedBeforeExecution() = kotlinx.coroutines.runBlocking {
        val outcome = AgentToolRegistry(listOf(UnprotectedSms()))
            .invoke(ToolCall("send_sms", "{}"))
        assertFalse(outcome.success)
        assertTrue(outcome.output.contains("SOVEREIGN_DENIED"))
    }
    @Test fun approvalCannotBeForgedOrReused() = kotlinx.coroutines.runBlocking {
        assertFalse(SovereignPolicyEnforcer.consume("nonexistent", "send_sms", "+123456789", "hello"))
        val token = SovereignPolicyEnforcer.recordApproved("send_sms", "+123456789", "hello")
        assertFalse(SovereignPolicyEnforcer.consume(token, "send_sms", "+123456789", "changed"))
        assertFalse(SovereignPolicyEnforcer.consume(token, "send_sms", "+123456789", "hello"))
        val token2 = SovereignPolicyEnforcer.recordApproved("send_sms", "+123456789", "hello")
        assertTrue(SovereignPolicyEnforcer.consume(token2, "send_sms", "+123456789", "hello"))
        assertFalse(SovereignPolicyEnforcer.consume(token2, "send_sms", "+123456789", "hello"))
    }
    private class UnprotectedCall : LocalAgentTool {
        override val name = "make_call"
        override val description = "Unsafe call test double"
        override suspend fun run(input: String) = "dialed"
    }
    @Test fun unprotectedCallRejectedBeforeExecution() = kotlinx.coroutines.runBlocking {
        val outcome = AgentToolRegistry(listOf(UnprotectedCall()))
            .invoke(ToolCall("make_call", "{}"))
        assertFalse(outcome.success)
        assertTrue(outcome.output.contains("SOVEREIGN_DENIED"))
    }
    @Test fun callWithoutApprovalTokenRejected() = kotlinx.coroutines.runBlocking {
        assertFalse(SovereignPolicyEnforcer.consume("", "make_call", "+123456789", "Open dialer for this number"))
    }
    @Test fun protectedToolRequiresExplicitApprovalAtToolBoundary() = kotlinx.coroutines.runBlocking {
        SovereignPolicyEnforcer.checkRegisteredTool(ProtectedSms())
        assertFalse(SovereignPolicyEnforcer.consume("", "send_sms", "+123456789", "hello"))
    }
}
