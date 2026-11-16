package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test

class DeepSeekResponsePolicyTest {
    @Test fun emptyFirstResponseRetriesExactlyOnce() {
        var calls = 0
        val answer = DeepSeekResponsePolicy.retryBlankOnce {
            calls++
            if (calls == 1) "   " else """{"type":"final","answer":"ok"}"""
        }
        assertEquals(2, calls)
        assertEquals("ok", AgentDecision.parse(requireNotNull(CentralResponseParser.parse(answer))).answer)
    }
    @Test fun validResponseIsNotRetried() {
        var calls = 0
        val answer = DeepSeekResponsePolicy.retryBlankOnce {
            calls++
            """{"type":"final","answer":"ok","reasoning":"hidden"}"""
        }
        assertEquals(1, calls)
        assertEquals("ok", AgentDecision.parse(answer).answer)
    }
    @Test fun repeatedBlankContentHasExplicitError() {
        var calls = 0
        try {
            DeepSeekResponsePolicy.retryBlankOnce { calls++; "  \n " }
            fail("Expected explicit empty-content error")
        } catch (e: DeepSeekEmptyContentException) {
            assertEquals(2, calls)
            assertTrue(e.message!!.contains("empty content"))
        }
    }
    @Test fun plainTextIsNotRejected() {
        assertEquals("Hello", AgentDecision.parse(requireNotNull(CentralResponseParser.parse("Hello"))).answer)
    }
    @Test fun metadataIsIgnored() {
        assertEquals("ok", AgentDecision.parse(requireNotNull(CentralResponseParser.parse("""{"type":"final","answer":"ok","thought":"extra"}"""))).answer)
    }
}
