package org.ecangi.agent.iaaa.whatsapp

import org.ecangi.agent.iaaa.FileWriteProof
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WhatsAppOwnerApprovalTest {
    private fun draft() = JSONObject().put("id", "synthetic-draft-0001").put("recipient", "96170000123")
        .put("anchor", "wamid.test").put("text", "نص / é 😀").put("origin", "https://owner.example")

    @Test fun bytesAgreeWithNodeAcrossArabicFrenchEmojiAndExactRecipient() {
        val time = 1730000000000L
        val nonce = "synthetic-nonce-123456"
        val digest = FileWriteProof.digest(WhatsAppOwnerApproval.bytes("1234567890", draft(), time, nonce))
        assertEquals("335517507cc263faa9d702c7106d5aa1d8579c5091b27d98dc725ddc27f81e17", digest)
        val altered = draft().put("recipient", "96170000124")
        assertNotEquals(digest, FileWriteProof.digest(WhatsAppOwnerApproval.bytes("1234567890", altered, time, nonce)))
    }

    @Test fun malformedUnicodeIsNeverSilentlyReplacedInTheSignature() {
        assertThrows(IllegalArgumentException::class.java) {
            WhatsAppOwnerApproval.bytes("1234567890", draft().put("text", "\uD800"), 1730000000000L, "nonce")
        }
    }
}
