package org.ecangi.agent.iaaa.promises

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CommitmentWhatsAppTest {
    private fun message(id: String, direction: String, body: String, at: Long, delivery: String? = null) =
        JSONObject().put("id", id).put("direction", direction).put("body", body).put("timestamp", at)
            .put("delivery", delivery)

    private val messages = JSONArray().put(message("2", "outbound", "I will bring it.", 1_798_000_100, "read"))
        .put(message("1", "inbound", "Can you bring it?", 1_798_000_000))
        .put(message("3", "outbound", "Never arrived", 1_798_000_200, "failed"))

    @Test fun aFailedSendIsNoCommitmentAndTheOrderIsTime() {
        val thread = CommitmentWhatsApp.thread("https://gate.example", "11111", "96170000000", messages)
        assertEquals(listOf("Can you bring it?", "I will bring it."), thread.texts.map { it.body })
        assertEquals(listOf(false, true), thread.texts.map { it.mine })
        assertEquals(1_798_000_000_000, thread.texts.first().at)
        assertEquals("+96170000000", thread.party)
    }

    @Test fun twoBusinessNumbersNeverShareAnAccount() {
        fun account(number: String) =
            CommitmentWhatsApp.thread("https://gate.example", number, "96170000000", messages).account
        assertNotEquals(account("11111"), account("22222"))
    }
}
