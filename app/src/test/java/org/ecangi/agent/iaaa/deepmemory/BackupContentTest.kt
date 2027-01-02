package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupContentTest {
    private fun message(at: Long, text: String) = ChatMessage(role = "user", content = text, timestamp = at)
    private fun session(vararg messages: ChatMessage) =
        ChatSession(id = "s", title = "Chat", messages = messages.toList(), updatedAt = messages.maxOf { it.timestamp })

    @Test fun joiningTwoHistoriesDropsNoMessageAndJoiningAgainChangesNothing() {
        val here = session(message(1, "one"), message(3, "three"))
        val copy = session(message(1, "one"), message(2, "two"))
        val joined = BackupContent.mergeSessions(listOf(here), listOf(copy))
        assertEquals(listOf("one", "two", "three"), joined.single().messages.map { it.content })
        assertEquals(3L, joined.single().updatedAt)
        assertEquals(joined, BackupContent.mergeSessions(joined, listOf(copy)))
    }

    @Test fun whatIsWrittenCanBeRestoredAndCarriesNoRecoveryCode() {
        val code = RecoveryCode.create().removePrefix("EAGLE-")
        val root = BackupContent.build(JSONArray(), JSONObject(), listOf(session(message(1, "my code is $code"))), 5)
        assertFalse(root.toString().contains(code))
        assertEquals(5L, root.getLong("exported"))
        val read = MemoryRestoreInput.parse(root.toString())
        assertTrue(read.sessions.single().messages.single().content.startsWith("my code is "))
    }

    @Test fun portableBackupDoesNotLeakSyntheticCredentialInAnOutputReference() {
        val withFiles = session(message(1, "saved").copy(outputs = listOf("created/api_key=SYNTHETIC_NEVER_EXPORT.pdf",
            "created/ordinary.pdf")))
        val raw = BackupContent.build(JSONArray(), JSONObject(), listOf(withFiles)).toString()
        assertFalse(raw.contains("SYNTHETIC_NEVER_EXPORT"))
        assertTrue(raw.contains("ordinary.pdf"))
    }

    @Test fun legacyCredentialSlotsCannotLeakIntoAPortableBackupOrRequireRestore() {
        val secret = FactStore.Fact("secret-fixture", "SYNTHETIC_PLAIN_VALUE", FactStore.Kind.FACT, 1L, 1L, slot =
            "client_secret")
        val normal = FactStore.Fact("ordinary-fixture", "ordinary preference", FactStore.Kind.FACT, 1L, 1L, slot =
            "project")
        val rows = JSONArray().put(FactStore.encode(secret)).put(FactStore.encode(normal))
        val out = BackupContent.build(rows, JSONObject(), emptyList())
        assertFalse(out.toString(), "SYNTHETIC_PLAIN_VALUE" in out.toString())
        assertEquals("ordinary-fixture", out.getJSONArray("facts").getJSONObject(0).getString("id"))
        assertEquals(1, out.getJSONArray("facts").length())
        assertEquals(2, rows.length())
    }

    @Test fun aPortableCopyOfAnUnchangedLocalMessageDoesNotDuplicateItOrLoseItsLocalDetails() {
        val local = session(message(1, "saved").copy(attachment = "local.pdf", outputs = listOf(
            "created/ordinary.pdf")))
        val portable = BackupContent.masked(listOf(local)).single()
        val merged = BackupContent.mergeSessions(listOf(local), listOf(portable))
        assertEquals(listOf(local), merged)
        val proof = JSONObject().also { ConversationRestoreProof.capture(it, listOf(local)) }
        assertEquals(0, ConversationRestoreProof.check(listOf(portable), merged, proof).messagesMissing)
    }
}
