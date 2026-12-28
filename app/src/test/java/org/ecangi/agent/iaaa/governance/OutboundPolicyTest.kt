package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.cleanv2.ChatSuggestions
import org.ecangi.agent.iaaa.IAAAPrompts
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.FactExtractor
import org.ecangi.agent.iaaa.research.DeepResearchPrompts
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboundPolicyTest {
    private fun m(role: String, text: String) = JSONObject().put("role", role).put("content", text)

    @Test fun theBackupSeesOnlyRecentTurnsAndNoPrivateData() {
        val msgs = JSONArray().put(m("system", "rules")).put(
            m("system", "OWNER PROFILE: Jounieh\n" + DeepMemory.MARKER))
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

    @Test fun onlyDeclaredTasksMayReachGemini() {
        fun may(role: String, text: String) = OutboundPolicy.mayReachGemini(JSONArray().put(m(role, text)))
        listOf(ChatPrompts.system("", "2026-12-23", "Asia/Beirut"), DeepResearchPrompts.SYSTEM,
            IAAAPrompts.systemMessages().getJSONObject(0).getString("content"),
            OutboundPolicy.LESSONS_HEAD + " below", OutboundPolicy.WHATSAPP_HEAD + "Summarize").forEach {
            assertTrue(it, may("system", it))
        }
        assertTrue(may("user", DeepResearchPrompts.report("q", emptyList())))
        val memory = FactExtractor.messages("I moved to Tyre", emptyList(), "2026-12-23")
        assertFalse(OutboundPolicy.mayReachGemini(memory))
        assertFalse(OutboundPolicy.mayReachGemini(ChatSuggestions.prompt("q", "Your salary is 900")))
        assertFalse(may("system", "Any future task"))
        assertFalse(may("user", "his notes"))
        assertFalse(OutboundPolicy.mayReachGemini(JSONArray()))
    }

    /** Every message under his role repeats his word; none of them is his question itself. */
    @Test fun inHisChatOnlyTheQuestionItselfReachesGemini() {
        val chat = JSONArray().put(m("system", ChatPrompts.OPENING)).put(m("user", "my salary story"))
            .put(m("assistant", "You live in Jounieh")).put(m("user", "User question: salary\nDocument: contract"))
            .put(m("assistant", "draft")).put(m("user", "Revise: Your salary is 900"))
        val out = checkNotNull(OutboundPolicy.forGemini(chat, "salary"))
        assertEquals(2, out.length())
        assertEquals("salary", out.getJSONObject(1).getString("content"))
        assertEquals(ChatPrompts.OPENING + "\n\n" + OutboundPolicy.QUESTION_ONLY,
            out.getJSONObject(0).getString("content"))
        assertNull(OutboundPolicy.forGemini(chat, null))   // no known owner words: nothing is guessed
        assertNull(OutboundPolicy.forGemini(JSONArray().put(m("system", "Any task")).put(m("user", "x")), "x"))
    }

    @Test fun fallbackReceivesOnlyFixedChatRulesNotOwnerSpecificToolAndProviderMetadata() {
        val marker = "SYNTHETIC_PRIVATE_CAPABILITY_ACCOUNT_4821"
        val chat = org.ecangi.agent.cleanv2.ChatTurn.systemMessages(
            listOf("private_tool" to marker), listOf("private module $marker"), "2026-12-28", "Asia/Beirut",
            mind = "private model $marker")
        val outgoing = checkNotNull(OutboundPolicy.forGemini(chat, "ordinary question")).toString()
        assertFalse(outgoing, marker in outgoing)
        assertTrue(outgoing, "ordinary question" in outgoing)
        assertEquals(2, OutboundPolicy.forGemini(chat, "ordinary question")!!.length())
    }

    @Test fun fallbackMasksOpaqueCredentialsBeforeTheQuestionLeavesThePhone() {
        val chat = JSONArray().put(m("system", ChatPrompts.OPENING))
        val question = """What happened? {"client_secret":"SYNTHETIC_OPAQUEA","refresh_token":"SYNTHETIC_OPAQUEB"}"""
        val sent = OutboundPolicy.forGemini(chat, question).toString()
        assertFalse(sent, "SYNTHETIC_OPAQUEA" in sent || "SYNTHETIC_OPAQUEB" in sent)
        assertTrue(sent, "What happened?" in sent)
    }

    /** SEC-17: one rule for every public service; ordinary questions about such words still go out whole. */
    @Test fun searchLosesTheCredentialAndKeepsTheQuestion() {
        for ((said, sent) in mapOf("weather Beirut access_token: fixture-opaque-5831" to "weather Beirut",
            "why does {\"refresh_token\": \"fixture-opaque-5831\"} fail" to "5831",
            "open https://a.example/x?sig=abc123def&b=2 page" to "abc123def",
            "Authorization: Bearer fixture-opaque-5831 rejected" to "5831")) {
            val out = OutboundPolicy.forSearch(said)
            if (sent.startsWith("weather")) assertEquals(sent, out) else assertFalse(out, sent in out)
        }
        for (plain in listOf("how to reset a password safely", "best access token practices for OAuth",
            "ما هي كلمة المرور القوية",
            "price of 2500 kg cement 2026")) assertEquals(plain, OutboundPolicy.forSearch(plain))
    }
}
