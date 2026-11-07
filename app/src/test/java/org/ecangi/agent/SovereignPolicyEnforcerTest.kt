package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test

class SovereignPolicyEnforcerTest {
    private class UnprotectedSms : LocalAgentTool {
        override val name = "send_sms"
        override val description = "Unsafe test double"
        override fun run(input: String) = "sent"
    }
    private class ProtectedSms : SovereignLocalTool {
        override val name = "send_sms"
        override val description = "High-risk test double"
        override val riskLevel = RiskLevel.HIGH_RISK
        override fun run(input: String) = "sent"
    }
    @Test fun unprotectedSmsRejectedBeforeExecution() {
        val outcome = AgentToolRegistry(listOf(UnprotectedSms()))
            .invoke(ToolCall("send_sms", "{}"))
        assertFalse(outcome.success)
        assertTrue(outcome.output.contains("SOVEREIGN_DENIED"))
    }
    @Test fun approvalCannotBeForgedOrReused() {
        assertFalse(SovereignPolicyEnforcer.consume("nonexistent", "send_sms", "+123456789", "hello"))
        val token = SovereignPolicyEnforcer.recordApproved("send_sms", "+123456789", "hello")
        assertFalse(SovereignPolicyEnforcer.consume(token, "send_sms", "+123456789", "changed"))
        assertFalse(SovereignPolicyEnforcer.consume(token, "send_sms", "+123456789", "hello"))
        val token2 = SovereignPolicyEnforcer.recordApproved("send_sms", "+123456789", "hello")
        assertTrue(SovereignPolicyEnforcer.consume(token2, "send_sms", "+123456789", "hello"))
        assertFalse(SovereignPolicyEnforcer.consume(token2, "send_sms", "+123456789", "hello"))
    }
    @Test fun protectedToolRequiresExplicitApprovalAtToolBoundary() {
        SovereignPolicyEnforcer.checkRegisteredTool(ProtectedSms())
        assertFalse(SovereignPolicyEnforcer.consume("", "send_sms", "+123456789", "hello"))
    }
}
