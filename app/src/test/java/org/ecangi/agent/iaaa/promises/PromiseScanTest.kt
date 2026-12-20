package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PromiseScanTest {
    private fun receipt(data: JSONObject, account: String = "account_fixture") = JSONObject()
        .put("success", true).put("read_only", true).put("promise_account", account).put("data", data).toString()

    private fun list(id: String) = JSONObject().put("omitted", 0).put("messages", JSONArray()
        .put(JSONObject().put("message_id", id).put("thread_id", "thread_123")))

    private fun message(id: String, text: String, peer: String) = JSONObject()
        .put("message_id", id).put("untrusted_body", text).put("promise_identity",
            JSONObject().put(peer, JSONObject().put("name", "Dana").put("address", "dana@example.test")))

    @Test fun observesOneThreadAndCallsOneToollessExtractionForBothDirections() = runBlocking {
        var reads = 0
        var calls = 0
        val mail = JSONObject().put("thread_id", "thread_123").put("omitted", 0).put("messages", JSONArray()
            .put(message("message_sent", "I will send the draft.", "to"))
            .put(message("message_inbox", "I will send the list.", "from")))
        val result = PromiseScan.collect({ receipt(list(if (it == "in:sent") "message_sent" else "message_inbox")) },
            { reads++; receipt(mail) }, {
                calls++
                assertFalse(it.contains("dana@example.test"))
                """{"promises":[{"sourceMessageId":"message_sent","what":"Send the draft","due":null,
                    "evidenceQuote":"I will send the draft."}]}"""
            }, 1)
        assertFalse(result.partial)
        assertEquals(1, reads)
        assertEquals(1, calls)
        assertEquals(PromiseKind.OWED_BY_OWNER, result.records.single().kind)
        assertEquals("dana@example.test", result.records.single().counterpartyAddress)
    }

    @Test fun truncatedThreadNeverReachesModelAndDoesNotHideOtherThreads() = runBlocking {
        val truncated = list("message_sent")
        val complete = list("message_inbox").apply {
            getJSONArray("messages").getJSONObject(0).put("thread_id", "thread_456")
        }
        val known = JSONObject().put("thread_id", "thread_456").put("omitted", 0)
            .put("messages", JSONArray().put(message("message_inbox", "I will send the list.", "from")))
        var calls = 0
        val result = PromiseScan.collect({ receipt(if (it == "in:sent") truncated else complete) }, {
            if (it == "thread_123") receipt(JSONObject().put("thread_id", it).put("omitted", 1))
            else receipt(known)
        }, {
            calls++
            assertFalse(it.contains("message_sent"))
            """{"promises":[{"sourceMessageId":"message_inbox","what":"Send the list","due":null,
                "evidenceQuote":"I will send the list."}]}"""
        }, 1)
        assertEquals(1, calls)
        assertEquals("message_inbox", result.records.single().sourceMessageId)
        assertTrue(result.partial)
    }

    @Test fun providerSecondPageIsReportedAsPartialWithoutInventingMoreResults() = runBlocking {
        val empty = JSONObject().put("omitted", 0).put("messages", JSONArray())
        val result = PromiseScan.collect({
            receipt(if (it == "in:sent") JSONObject(empty.toString()).put("more", true) else empty)
        }, { error("must not read an unobserved thread") }, { error("must not call model") }, 1)
        assertTrue(result.partial)
        assertTrue(result.records.isEmpty())
    }

    @Test fun fullThreadWithUnavailableBodyDoesNotProducePromises() = runBlocking {
        val empty = JSONObject().put("omitted", 0).put("messages", JSONArray())
        val unavailable = message("message_sent", "I will send the draft.", "to").put("body_truncated", true)
        val mail = JSONObject().put("thread_id", "thread_123").put("omitted", 0)
            .put("messages", JSONArray().put(unavailable))
        val result = PromiseScan.collect({ receipt(if (it == "in:sent") list("message_sent") else empty) },
            { receipt(mail) }, { error("must not extract from an incomplete thread") }, 1)
        assertTrue(result.partial)
        assertTrue(result.records.isEmpty())
    }

    @Test fun changedAccountAbortsTheScanBeforeAnyModelCall() = runBlocking {
        val error = runCatching {
            PromiseScan.collect({
                receipt(list("message_sent"), if (it == "in:sent") "account_fixture" else "different")
            }, { error("must not read") }, { error("must not call the model") }, 1)
        }.exceptionOrNull()
        assertEquals("GMAIL_ACCOUNT_CHANGED", error?.message)
    }
}
