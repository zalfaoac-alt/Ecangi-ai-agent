package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test

class AgentDecisionTest {
    @Test fun rejectsMalformedBeforeGate() {
        listOf("", "not json", "[]", "{}", """{"type":"tool","tool":"send_sms","arguments":"oops"}""",
            """{"type":"tool","tool":"unknown","arguments":{}}""",
            """{"type":"final","answer":""}""").forEach { raw ->
            assertThrows(Exception::class.java) { AgentDecision.parse(raw) }
        }
    }
    @Test fun acceptsTypedDecision() {
        val decision = AgentDecision.parse("""{"type":"tool","tool":"clock","arguments":{}}""")
        assertEquals("clock", decision.tool)
        assertNotNull(decision.arguments)
    }
}
