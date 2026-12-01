package org.ecangi.agent.iaaa.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class OutboundGatewayTest {
    @Test fun hostOnlyNoPathNoQuery() {
        assertEquals("api.deepseek.com", OutboundGateway.hostOf("https://API.DeepSeek.com/v1/chat?key=SECRET"))
    }

    @Test fun ledgerKeepsHostPurposeSizeAndNeverTheSecretQuery() {
        val before = OutboundGateway.entries().size
        val e = OutboundGateway.record("https://generativelanguage.googleapis.com/v1/models?key=SECRET", "voice", 120, now = 5)
        assertEquals("generativelanguage.googleapis.com", e.host)
        assertEquals("voice", e.purpose)
        assertEquals(120L, e.bytes)
        assertFalse(e.toString().contains("SECRET"))
        assertEquals(before + 1, OutboundGateway.entries().size)
    }

    @Test fun ledgerIsBounded() {
        repeat(OutboundGateway.MAX_ENTRIES + 20) { OutboundGateway.record("https://a.example/x", "test", 1) }
        assertEquals(OutboundGateway.MAX_ENTRIES, OutboundGateway.entries().size)
    }

    @Test fun purposeIsRequired() {
        assertThrows(IllegalArgumentException::class.java) { OutboundGateway.record("https://a.example", " ", 1) }
    }
}
