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

    @Test fun aNoteNobodyDeclaredPublicStaysOnThePhone() {
        val msgs = JSONArray().put(m("system", "rules")).put(m("system", "Owner's situation now: dentist"))
            .put(m("system", "any future note")).put(m("system", "Current device time: 10:00"))
            .put(m("assistant", OutboundPolicy.MAIL_LIST_HEAD + ": bank letter")).put(m("user", "q"))
        val out = OutboundPolicy.forFallback(msgs.put(m("assistant", OutboundPolicy.MAIL_LIST_HEAD + ": rent letter"))
            .put(m("user", "and now?"))).toString()
        listOf("dentist", "future note", "bank letter", "rent letter").forEach { assertFalse(it, out.contains(it)) }
        listOf("rules", "10:00", "and now?").forEach { assertTrue(it, out.contains(it)) }
        val research = JSONArray().put(m("system", OutboundPolicy.LESSONS_HEAD + " below")).put(m("user", "q"))
        assertFalse(OutboundPolicy.forFallback(research).toString().contains(OutboundPolicy.LESSONS_HEAD))
    }
}
