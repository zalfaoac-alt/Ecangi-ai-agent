package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MemoryBackupTest {
    private fun msg(t: Long, role: String, text: String) = ChatMessage(role, text, t)

    @Test fun mergingTwoPhonesLosesNoMessage() {
        val mine = listOf(ChatSession("s1", "a", listOf(msg(1, "user", "س1"), msg(2, "assistant", "ج1")), 2))
        val incoming = listOf(
            ChatSession("s1", "a", listOf(msg(1, "user", "س1"), msg(3, "user", "س2")), 3),
            ChatSession("s2", "b", listOf(msg(5, "user", "جديد")), 5))
        val merged = MemoryBackup.mergeSessions(mine, incoming)
        assertEquals(listOf("s2", "s1"), merged.map { it.id })
        assertEquals(listOf("س1", "ج1", "س2"), merged.first { it.id == "s1" }.messages.map { it.content })
    }

    @Test fun backupCarriesFactsSummariesAndConversations() {
        val json = MemoryBackup.build(JSONArray().put(JSONObject().put("id", "f")), JSONObject().put("k", JSONObject()),
            listOf(ChatSession("s1", "a", listOf(msg(1, "user", "س")), 1)), now = 7)
        assertEquals("eagle-memory", json.getString("format"))
        assertEquals(1, json.getJSONArray("facts").length())
        assertEquals(1, json.getJSONArray("sessions").length())
        assertFalse(json.toString().contains("api_key"))
    }

    @Test fun readableCopyShowsProfileFactsAndHistory() {
        val f1 = FactStore.Fact("1", "يعمل من الهاتف فقط", FactStore.Kind.PROFILE, 0, 0)
        val f2 = FactStore.Fact("2", "هاتفه الجديد", FactStore.Kind.FACT, 0, 0, listOf(FactStore.Version("Realme C67", 0)))
        val md = MemoryBackup.markdown(listOf(f1, f2), listOf(ChatSession("s", "عنوان", listOf(msg(1, "user", "مرحبا")), 1)))
        assertTrue(md.contains("- يعمل من الهاتف فقط")); assertTrue(md.contains("سابقاً: Realme C67")); assertTrue(md.contains("**أنت:** مرحبا"))
    }

    @Test fun secretsTypedInAChatAreMaskedInTheBackup() {
        val s = listOf(ChatSession("s", "t", listOf(msg(1, "user", "رقم بطاقتي 4111 1111 1111 1111")), 1))
        val out = MemoryBackup.build(JSONArray(), JSONObject(), s).toString()
        assertFalse(out.contains("4111")); assertTrue(MemoryBackup.masked(s).single().messages.single().content.contains("•••"))
    }

    @Test fun knownSecretsDoNotLeakThroughBackupMetadataOrOtherMemoryStores() {
        val facts = JSONArray().put(JSONObject().put("id", "shared-fact-id").put("history",
            JSONArray().put(JSONObject().put("text", "password: FactHistorySecret"))))
        val summaries = JSONObject().put("s", JSONObject().put("covered", 2).put("text", "API key: SummarySecret"))
        val verification = JSONObject().put("answer", "password: VerificationSecret")
            .put("source", "https://example.test/page?token=QuerySecret&public=1").toString()
        val message = ChatMessage("user", "Some ordinary content", 1, verification = verification,
            unverifiedLabel = "OTP: LabelSecret", attachment = "content://private/UndeliverableLocation")
        val sessions = listOf(ChatSession("s", "password: TitleSecret", listOf(message), 1))
        val out = MemoryBackup.build(facts, summaries, sessions).toString()
        listOf("TitleSecret", "VerificationSecret", "LabelSecret", "QuerySecret",
            "FactHistorySecret", "SummarySecret", "UndeliverableLocation").forEach { assertFalse(it, out.contains(it)) }
        assertTrue(out.contains("shared-fact-id"))
        assertTrue(out.contains("ordinary content"))
        assertTrue(out.contains("public=1"))
        assertTrue(MemoryBackup.markdown(emptyList(), sessions).contains("ordinary content"))
        assertFalse(MemoryBackup.markdown(emptyList(), sessions).contains("TitleSecret"))
    }

    @Test fun theBackupFileIsEncryptedAndOpensWithThePassphrase() {
        val salt = MemoryCrypto.newSalt()
        val key = MemoryCrypto.passphraseKey("my backup pass".toCharArray(), salt)
        val json = MemoryBackup.build(org.json.JSONArray().put(org.json.JSONObject().put("id", "1").put("text", "يسكن في زوق مصبح")),
            org.json.JSONObject(), emptyList()).toString()
        val file = MemoryBackup.seal(key, salt, json)
        assertFalse(String(file, Charsets.ISO_8859_1).contains("eagle-memory"))
        assertEquals(json, MemoryBackup.openBytes(file, "my backup pass".toCharArray()))
        assertTrue(runCatching { MemoryBackup.openBytes(file, "wrong".toCharArray()) }.isFailure)
        assertEquals("{\"format\":\"eagle-memory\"}", MemoryBackup.openBytes("{\"format\":\"eagle-memory\"}".toByteArray(), null))  // older readable files
    }

    @Test fun anImportedAnswerKeepsItsTextButDoesNotImportTheSourceBadgeOrOverrideLocalProof() {
        val text = "Locally checked content"
        val mine = msg(1, "assistant", text).copy(verification = "local-evidence")
        val same = mine.copy(verification = "foreign-evidence")
        val other = msg(2, "assistant", "A restored claim.")
            .copy(verification = "foreign-evidence", unverifiedLabel = "foreign-label")
        val sessions = MemoryBackup.mergeSessions(listOf(ChatSession("s", "t", listOf(mine), 1)),
            listOf(ChatSession("s", "t", listOf(same, other), 2)))
        val restored = sessions.single().messages
        assertEquals(listOf(mine, other.copy(
            verification = "restored-source-verification-unavailable", unverifiedLabel = null)), restored)
        assertNull(org.ecangi.agent.iaaa.cite.VerificationCodec.decode(restored[1].verification))
    }
}
