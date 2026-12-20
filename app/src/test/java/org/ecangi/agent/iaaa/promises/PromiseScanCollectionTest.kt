package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class PromiseScanCollectionTest {
    @Test fun eachGmailAndModelCallbackRemainsBehindTheSameAuthorityChecks() = runBlocking {
        val fixture = OrderedScan()
        val result = fixture.collect()
        assertFalse(result.partial)
        assertEquals(setOf(ReviewedPromiseSource("thread_a", "message_a")), result.reviewed)
        assertEquals(listOf("gate", "sent", "gate", "received", "gate", "thread", "gate", "gate", "model"),
            fixture.events)
    }

    @Test fun cancellationAtFinalModelGateIsTerminalWithoutInvokingModel() = runBlocking {
        val fixture = OrderedScan()
        val stop = CancellationException("owner revoked during preparation")
        fixture.onCheck = { if (fixture.events.takeLast(3) == listOf("thread", "gate", "gate")) throw stop }
        val error = runCatching { fixture.collect() }.exceptionOrNull()
        assertSame(stop, error)
        assertEquals(listOf("gate", "sent", "gate", "received", "gate", "thread", "gate", "gate"), fixture.events)
    }

    private class OrderedScan {
        val events = mutableListOf<String>()
        var onCheck: () -> Unit = {}

        suspend fun collect() = PromiseScanCollection.collect(
            PromiseScanCollection.Callbacks(::list, null, ::thread, ::model, ::check),
            1L, null, "account_fixture"
        )

        private fun check() {
            events += "gate"
            onCheck()
        }

        private fun list(query: String): String {
            val sent = query == "in:sent"
            events += if (sent) "sent" else "received"
            return receipt(GmailReadSummary.SLUG, page(if (sent) JSONArray().put(row()) else JSONArray()))
        }

        private fun thread(threadId: String): String {
            assertEquals("thread_a", threadId)
            events += "thread"
            val peer = JSONObject().put("name", "Fixture").put("address", "fixture@example.test")
            val message = row().put("untrusted_body", "I will send the file.")
                .put("promise_identity", JSONObject().put("to", peer))
            return receipt(GmailReadSummary.THREAD_SLUG, page(JSONArray().put(message)).put("thread_id", threadId))
        }

        private fun model(prompt: String): String {
            events += "model"
            check(prompt.contains("message_a"))
            return """{"promises":[]}"""
        }

        private fun row() = JSONObject().put("message_id", "message_a").put("thread_id", "thread_a")

        private fun page(messages: JSONArray) = JSONObject().put("messages", messages).put("omitted", 0)
            .put("more", false)

        private fun receipt(slug: String, data: JSONObject) = JSONObject().put("toolkit", "gmail").put("slug", slug)
            .put("read_only", true).put("success", true).put("result_type", "completed")
            .put("promise_account", "account_fixture").put("data", data).toString()
    }
}
