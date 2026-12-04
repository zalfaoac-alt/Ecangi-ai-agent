package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OutboundPolicyTest {
    private fun m(role: String, text: String) = JSONObject().put("role", role).put("content", text)

    @Test fun aPlanDerivedFromPrivateContextIsNeverSentToTextFallback() {
        val marker = org.ecangi.agent.iaaa.understanding.RequestUnderstanding.PRIVATE_HINT_HEADER
        val msgs = JSONArray().put(m("system", "public rule"))
            .put(m("system", "$marker private-plan-context"))
            .put(m("user", "ordinary question"))
        val clean = OutboundPolicy.forFallback(msgs).toString()
        assertFalse(clean.contains("private-plan-context"))
        assertTrue(clean.contains("ordinary question"))
        assertTrue(clean.contains("public rule"))
    }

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

    @Test fun anAttachmentAndItsDerivedTurnsStayOutOfTextFallbackEvenPastTheRecentWindow() {
        for (label in listOf("Document", "Image file", "Audio file")) {
            val owner = "Please summarize.\nUse one sentence."
            val framed = ActionPolicy.ownerBlock(owner) + "$label: private-name\nextract-only"
            val msgs = JSONArray().put(m("system", "system-evidence-echo")).put(m("user", framed))
                .put(m("assistant", "assistant-evidence-echo"))
                .put(m("user", "revision-evidence-echo"))
                .put(m("tool", "tool-evidence-echo"))
                .put(m("system", "late-system-evidence-echo"))
                .put(m("user", "language-evidence-echo"))
            val clean = OutboundPolicy.forFallback(msgs)
            assertEquals(2, clean.length())
            assertEquals(owner, clean.getJSONObject(1).getString("content"))
            listOf("extract-only", "private-name", "evidence-echo").forEach { assertFalse(clean.toString().contains(it)) }
            assertTrue(clean.getJSONObject(0).getString("content").contains("could not inspect it"))
        }
    }

    @Test fun legacyAttachmentIsWithheldWhileAnOrdinaryTextTurnStillFallsBack() {
        val frame = ActionPolicy.QUESTION_PREFIX + "Summarize.\nDocument: private.txt\nold-private-extract"
        val protected = OutboundPolicy.forFallback(JSONArray().put(m("user", frame)))
        assertEquals("Summarize.", protected.getJSONObject(1).getString("content"))
        assertFalse(protected.toString().contains("old-private-extract"))

        val ordinary = "User question: What does this phrase mean?"
        val clean = OutboundPolicy.forFallback(JSONArray().put(m("system", "ordinary rules")).put(m("user", ordinary)))
        assertEquals("ordinary rules", clean.getJSONObject(0).getString("content"))
        assertEquals(ordinary, clean.getJSONObject(1).getString("content"))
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
