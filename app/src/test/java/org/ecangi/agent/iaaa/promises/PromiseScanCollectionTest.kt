package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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

    @Test fun unreadableAutomatedHistoryDoesNotHideVerifiedNewPromise() = runBlocking {
        val fixture = OrderedScan().apply {
            returnsPromise = true
            historical = historyRow(true)
        }
        val result = fixture.collect()
        assertTrue(result.partial)
        assertEquals("message_a", result.records.single().sourceMessageId)
        assertEquals("I will send the file.", result.records.single().evidenceQuote)
        assertEquals(setOf(ReviewedPromiseSource("thread_a", "message_a")), result.reviewed)
        assertFalse(fixture.modelInput.orEmpty().contains("historical"))
    }

    @Test fun missingHumanOrUnidentifiedHistoryStillBlocksThread() = runBlocking {
        val noAuthor = historyRow(true).apply { getJSONObject("promise_identity").remove("from") }
        for (history in listOf(historyRow(false), historyRow("true"), historyRow(null), noAuthor)) {
            val fixture = OrderedScan().apply { historical = history; returnsPromise = true }
            val result = fixture.collect()
            assertTrue(result.partial)
            assertTrue(result.records.isEmpty())
            assertTrue(result.reviewed.isEmpty())
            assertFalse(fixture.events.contains("model"))
        }
    }

    @Test fun unreadableSelectedAutomationAndOmittedParentStillBlockThread() = runBlocking {
        val selected = OrderedScan().apply { historical = historyRow(true); selectedHistory = true }
        val omitted = OrderedScan().apply { historical = historyRow(true); omittedCount = 1 }
        for (fixture in listOf(selected, omitted)) {
            val result = fixture.collect()
            assertTrue(result.partial)
            assertTrue(result.records.isEmpty())
            assertTrue(result.reviewed.isEmpty())
            assertFalse(fixture.events.contains("model"))
        }
    }

    private fun historyRow(automated: Any?): JSONObject = JSONObject().put("message_id", "historical")
        .put("body_unavailable", true).apply {
            if (automated != null) put("promise_identity", JSONObject().put("automated", automated).put("from",
                JSONObject().put("name", "System").put("address", "noreply@example.test")))
        }

    private class OrderedScan {
        val events = mutableListOf<String>()
        var onCheck: () -> Unit = {}
        var historical: JSONObject? = null
        var selectedHistory = false
        var omittedCount = 0
        var returnsPromise = false
        var modelInput: String? = null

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
            val messages = JSONArray()
            if (sent) messages.put(row())
            if (!sent && selectedHistory) {
                messages.put(JSONObject().put("message_id", "historical").put("thread_id", "thread_a"))
            }
            return receipt(GmailReadSummary.SLUG, page(messages))
        }

        private fun thread(threadId: String): String {
            assertEquals("thread_a", threadId)
            events += "thread"
            val peer = JSONObject().put("name", "Fixture").put("address", "fixture@example.test")
            val message = row().put("untrusted_body", "I will send the file.")
                .put("promise_identity", JSONObject().put("to", peer))
            val messages = JSONArray()
            historical?.let { messages.put(it) }
            messages.put(message)
            return receipt(GmailReadSummary.THREAD_SLUG,
                page(messages).put("thread_id", threadId).put("omitted", omittedCount))
        }

        private fun model(prompt: String): String {
            events += "model"
            check(prompt.contains("message_a"))
            modelInput = prompt
            val quote = "I will send the file."
            return if (!returnsPromise) """{"promises":[]}""" else JSONObject().put("promises",
                JSONArray().put(JSONObject().put("sourceMessageId", "message_a")
                    .put("what", quote).put("due", JSONObject.NULL).put("evidenceQuote", quote))).toString()
        }

        private fun row() = JSONObject().put("message_id", "message_a").put("thread_id", "thread_a")

        private fun page(messages: JSONArray) = JSONObject().put("messages", messages).put("omitted", 0)
            .put("more", false)

        private fun receipt(slug: String, data: JSONObject) = JSONObject().put("toolkit", "gmail").put("slug", slug)
            .put("read_only", true).put("success", true).put("result_type", "completed")
            .put("promise_account", "account_fixture").put("data", data).toString()
    }
}
