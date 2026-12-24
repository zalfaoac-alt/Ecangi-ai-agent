package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure helpers of MemoryBackup: masking, the readable copy, session merging and the sealed file. */
class MemoryBackupMoreTest {
    private fun fact(id: String, text: String, kind: FactStore.Kind, history: List<FactStore.Version> = emptyList(),
                     trashed: Boolean = false) =
        FactStore.Fact(id, text, kind, 1, 1, history = history, trashed = trashed)

    private fun session(id: String, updatedAt: Long, vararg messages: ChatMessage) =
        ChatSession(id, "title $id", messages.toList(), updatedAt)

    @Test fun maskingCleansEveryFieldOfAMessageAndDropsThePhoneLocalAttachment() {
        val secret = ChatMessage("assistant", "the password: hunter22 is set", 5, verification = "legacy-lines",
            rawReply = "token sk-abcdefghijklmnopqrstuv", unverifiedLabel = "password: hunter22",
            attachment = "/storage/emulated/0/x.png")
        val s = ChatSession("s", "my password: hunter22", listOf(secret), 5)
        val masked = MemoryBackup.masked(listOf(s)).single()
        val m = masked.messages.single()
        assertFalse(masked.title.contains("hunter22"))
        assertFalse(m.content.contains("hunter22"))
        assertFalse(m.rawReply!!.contains("sk-abcdefghijklmnopqrstuv"))
        assertFalse(m.unverifiedLabel!!.contains("hunter22"))
        assertEquals("legacy-lines", m.verification)
        assertNull(m.attachment)
        assertEquals(5L, m.timestamp)
    }

    @Test fun aVerificationRecordIsMaskedInsideItsJsonOrDroppedWhenItIsNotJson() {
        val nested = ChatMessage("assistant", "a", 1, verification = """{"note":"password: hunter22","n":1}""")
        val broken = ChatMessage("assistant", "b", 2, verification = "not json at all")
        val plain = ChatMessage("user", "c", 3)
        val out = MemoryBackup.masked(listOf(session("s", 3, nested, broken, plain))).single().messages
        val kept = out[0].verification!!
        assertFalse(kept.contains("hunter22"))
        assertEquals(1, JSONObject(kept).getInt("n"))
        assertNull(out[1].verification)
        assertNull(out[2].verification)
        assertNull(out[2].rawReply)
    }

    @Test fun theReadableCopyListsProfileFactsAndHistoryAndSkipsTrash() {
        val facts = listOf(
            fact("p", "Name: Rami", FactStore.Kind.PROFILE),
            fact("f", "Lives in Sidon", FactStore.Kind.FACT,
                listOf(FactStore.Version("Lives in Tyre", 1), FactStore.Version("Lives in Saida", 2))),
            fact("t", "Deleted profile line", FactStore.Kind.PROFILE, trashed = true),
            fact("u", "Deleted fact line", FactStore.Kind.FACT, trashed = true))
        val md = MemoryBackup.markdown(facts, emptyList())
        assertTrue(md.contains("- Name: Rami"))
        assertTrue(md.contains("- Lives in Sidon"))
        assertTrue(md.contains("Lives in Tyre ← Lives in Saida"))
        assertFalse(md.contains("Deleted profile line"))
        assertFalse(md.contains("Deleted fact line"))
        assertTrue(md.contains("Conversations (0)"))
    }

    @Test fun theReadableCopyLabelsWhoSpokeAndKeepsEachMessageOnOneLine() {
        val chat = session("s", 2, ChatMessage("user", "line1\nline2", 1), ChatMessage("assistant", "reply", 2))
        val md = MemoryBackup.markdown(emptyList(), listOf(chat))
        assertTrue(md.contains("### title s"))
        assertTrue(md.contains("**أنت:** line1 line2"))
        assertTrue(md.contains("**Eagle:** reply"))
        assertTrue(md.contains("Conversations (1)"))
    }

    @Test fun mergingJoinsMessagesOnceKeepsTheNewerTimeAndOrdersByRecency() {
        val m1 = ChatMessage("user", "one", 1)
        val m2 = ChatMessage("assistant", "two", 2)
        val mine = listOf(session("S1", 1, m1))
        val incoming = listOf(session("S1", 5, m2, m1), session("S2", 3, m1))
        val merged = MemoryBackup.mergeSessions(mine, incoming)
        assertEquals(listOf("S1", "S2"), merged.map { it.id })
        assertEquals(listOf(1L, 2L), merged[0].messages.map { it.timestamp })
        assertEquals(5L, merged[0].updatedAt)
        val newerHere = MemoryBackup.mergeSessions(listOf(session("S1", 9, m1)), listOf(session("S1", 2, m2)))
        assertEquals(9L, newerHere.single().updatedAt)
        assertEquals(2, newerHere.single().messages.size)
    }

    @Test fun aSealedBackupNeedsItsPassphraseWhileAReadableFileDoesNot() {
        val salt = ByteArray(16) { (it + 1).toByte() }
        val pass = "a long enough passphrase".toCharArray()
        val key = MemoryCrypto.passphraseKey(pass, salt)
        val json = """{"format":"eagle-memory","version":1,"exported":1}"""
        val sealed = MemoryBackup.seal(key, salt, json)
        assertTrue(MemoryCrypto.isBackup(sealed))
        assertArrayEquals(json.toByteArray(Charsets.UTF_8), MemoryCrypto.openBackupWithKey(key, sealed))
        assertThrows(IllegalArgumentException::class.java) { MemoryBackup.openBytes(sealed, null) }
        assertEquals(json, MemoryBackup.openBytes(sealed, pass.clone()))
        assertEquals(json, MemoryBackup.openBytes(json.toByteArray(Charsets.UTF_8), "ignored".toCharArray()))
    }

    @Test fun theBuiltBackupCarriesTheFormatVersionAndMaskedSessions() {
        val chat = session("s", 4, ChatMessage("user", "my pin: 4821 please", 4, attachment = "/tmp/a.png"))
        val out = MemoryBackup.build(org.json.JSONArray(), JSONObject(), listOf(chat), now = 77)
        assertEquals("eagle-memory", out.getString("format"))
        assertEquals(1, out.getInt("version"))
        assertEquals(77L, out.getLong("exported"))
        val text = out.toString()
        assertFalse(text.contains("4821"))
        assertFalse(text.contains("/tmp/a.png"))
        assertEquals(0, out.getJSONArray("facts").length())
        assertEquals("No memory records to restore.", MemoryBackup.EMPTY_RESTORE_RESULT)
    }
}
