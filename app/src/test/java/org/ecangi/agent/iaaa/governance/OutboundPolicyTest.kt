package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OutboundPolicyTest {
    private fun m(role: String, text: String) = JSONObject().put("role", role).put("content", text)

    @Test fun theBackupSeesOnlyRecentTurnsAndNoPrivateData() {
        val msgs = JSONArray().put(m("system", "rules")).put(m("system", "OWNER PROFILE: Jounieh\n" + DeepMemory.MARKER))
            .put(m("user", "old question about my divorce")).put(m("assistant", "old answer"))
            .put(m("user", "q2")).put(m("assistant", "a2")).put(m("tool", "dentist at 5pm"))
            .put(m("user", "my card 4111 1111 1111 1111, what now?"))
        val out = OutboundPolicy.forFallback(msgs).toString()
        assertTrue(out.contains("rules"))
        listOf("Jounieh", "divorce", "dentist", "4111 1111").forEach { assertFalse(it, out.contains(it)) }
        assertTrue(out.contains("what now?"))
    }

    @Test fun searchQueriesNeverCarrySecrets() {
        assertFalse(OutboundPolicy.forSearch("IBAN LB62099900000001001901229114 bank").contains("LB62"))
        assertEquals("weather Beirut", OutboundPolicy.forSearch("weather Beirut"))
    }

    @Test fun ordinaryQueriesStayWholeAndBareSecretsAreNeverSent() {
        assertEquals("best password manager", OutboundPolicy.forSearch("best password manager"))
        assertEquals("OTP not received", OutboundPolicy.forSearch("OTP not received"))
        assertEquals("", OutboundPolicy.forSearch("4111 1111 1111 1111"))
        assertEquals("reset wifi", OutboundPolicy.forSearch("reset wifi password: hunter2"))
    }
}
