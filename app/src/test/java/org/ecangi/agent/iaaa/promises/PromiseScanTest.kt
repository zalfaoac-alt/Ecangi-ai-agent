package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromiseScanTest {
    private fun receipt(
        data: JSONObject, account: String = "account_fixture",
        slug: String = if (data.has("thread_id")) GmailReadSummary.THREAD_SLUG else GmailReadSummary.SLUG
    ) = JSONObject().put("success", true).put("read_only", true).put("promise_account", account).put("data", data)
        .put("toolkit", "gmail").put("slug", slug).put("result_type", "completed").toString()

    private fun list(id: String, thread: String = "thread_123") = JSONObject().put("omitted", 0)
        .put("more", false).put("messages", JSONArray()
        .put(JSONObject().put("message_id", id).put("thread_id", thread)))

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
        assertEquals(setOf(ReviewedPromiseSource("thread_123", "message_sent"),
            ReviewedPromiseSource("thread_123", "message_inbox")), result.reviewed)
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
        assertEquals(setOf(ReviewedPromiseSource("thread_456", "message_inbox")), result.reviewed)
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

    @Test fun secondPageIsBoundedBeforeExtractionAndCursorNeverReachesTheModel() = runBlocking {
        val empty = JSONObject().put("omitted", 0).put("messages", JSONArray()).put("more", false)
        val first = list("message_first", "thread_first").put("more", true).put("promise_next_page", "cursor-fixture")
        val second = list("message_second", "thread_second").put("more", true).put("promise_next_page", "third-fixture")
        val cursors = mutableListOf<String>()
        val ids = mutableListOf<String>()
        val result = PromiseScan.collect(
            { receipt(if (it == "in:sent") first else empty) },
            { thread ->
                val id = "message_" + thread.substringAfter('_')
                ids += id
                receipt(JSONObject().put("thread_id", thread).put("omitted", 0)
                    .put("messages", JSONArray().put(message(id, "I will send the draft.", "to"))))
            },
            { prompt ->
                assertFalse(prompt.contains("cursor-fixture"))
                assertFalse(prompt.contains("third-fixture"))
                """{"promises":[]}"""
            }, 1,
            PromiseScan.CollectionAccess(nextPage = { query, cursor ->
                assertEquals("in:sent", query)
                cursors += cursor
                receipt(second)
            })
        )
        assertEquals(listOf("cursor-fixture"), cursors)
        assertEquals(listOf("message_first", "message_second"), ids)
        assertTrue(result.partial)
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

    @Test fun sealedThreadReceiptWithMissingDataDoesNotDiscardOtherCompletedThreads() = runBlocking {
        val sent = list("message_sent")
        val received = list("message_inbox", "thread_456")
        val lost = receipt(JSONObject()).let(::JSONObject).removeData()
        val body = "I will send the list."
        val mail = JSONObject().put("thread_id", "thread_456").put("omitted", 0)
            .put("messages", JSONArray().put(message("message_inbox", body, "from")))
        val result = PromiseScan.collect(
            { receipt(if (it == "in:sent") sent else received) },
            { if (it == "thread_123") lost else receipt(mail, slug = GmailReadSummary.THREAD_SLUG) },
            {
                """{"promises":[{"sourceMessageId":"message_inbox","what":"$body",
                    "due":null,"evidenceQuote":"$body"}]}"""
            },
            1
        )
        assertTrue(result.partial)
        assertEquals("message_inbox", result.records.single().sourceMessageId)
        assertEquals(setOf(ReviewedPromiseSource("thread_456", "message_inbox")), result.reviewed)
    }

    @Test fun malformedCompletedThreadProjectionDoesNotLoseOtherThreads() = runBlocking {
        val sent = list("message_first", "thread_111").apply {
            getJSONArray("messages").put(JSONObject().put("message_id", "message_bad").put("thread_id", "thread_222"))
        }
        val received = list("message_last", "thread_333")
        val body = "I will send the file."
        val calls = mutableListOf<String>()
        val result = PromiseScan.collect({ receipt(if (it == "in:sent") sent else received) }, { thread ->
            val row = when (thread) {
                "thread_111" -> message("message_first", body, "to")
                "thread_222" -> message("message_bad", body, "to").put("promise_identity", "not an object")
                else -> message("message_last", body, "from")
            }
            receipt(JSONObject().put("thread_id", thread).put("omitted", 0).put("messages", JSONArray().put(row)))
        }, { prompt ->
            assertFalse(prompt.contains("message_bad"))
            val id = if (prompt.contains("message_first")) "message_first" else "message_last"
            calls += id
            """{"promises":[{"sourceMessageId":"$id","what":"$body","due":null,"evidenceQuote":"$body"}]}"""
        }, 1)
        assertTrue(result.partial)
        assertEquals(listOf("message_first", "message_last"), calls)
        assertEquals(calls, result.records.map { it.sourceMessageId })
        assertEquals(setOf(ReviewedPromiseSource("thread_111", "message_first"),
            ReviewedPromiseSource("thread_333", "message_last")), result.reviewed)
    }

    @Test fun wrongToolReceiptStopsBeforeFurtherReadsOrExtraction() = runBlocking {
        var reads = 0
        val thrown = runCatching {
            PromiseScan.collect({
                reads++
                receipt(list("message_sent"), slug = GmailReadSummary.MESSAGE_SLUG)
            }, { error("must not read a thread") }, { error("must not extract") }, 1)
        }.exceptionOrNull()
        assertEquals("GMAIL_RECEIPT_MISMATCH", thrown?.message)
        assertEquals(1, reads)
    }

    @Test fun revocationAtThreadReceiptPreventsModelDispatch() = runBlocking {
        var enabled = true
        val sent = list("message_sent")
        val empty = JSONObject().put("omitted", 0).put("more", false).put("messages", JSONArray())
        val mail = JSONObject().put("thread_id", "thread_123").put("omitted", 0)
            .put("messages", JSONArray().put(message("message_sent", "I will send the draft.", "to")))
        val failure = runCatching {
            PromiseScan.collect({ receipt(if (it == "in:sent") sent else empty) },
                { enabled = false; receipt(mail) }, { error("must not dispatch model after revocation") },
                1, PromiseScan.CollectionAccess(checkAuthority = { if (!enabled) throw PromiseScan.Unavailable() }))
        }.exceptionOrNull()
        assertTrue(failure is PromiseScan.Unavailable)
    }

    @Test fun costOrUnknownOutcomeStopsBeforeSecondPage() = runBlocking {
        listOf("charge", "unknown").forEach { outcome ->
            var reads = 0
            val error = runCatching {
                PromiseScan.collect({
                    reads++
                    JSONObject(receipt(list("message_sent"))).apply {
                        if (outcome == "charge") put("instant_charge", JSONObject())
                        else put("result_type", "OUTCOME_UNKNOWN")
                    }.toString()
                }, { error("must not read thread") }, { error("must not dispatch model") }, 1)
            }.exceptionOrNull()
            assertEquals(if (outcome == "charge") "GMAIL_CHARGE_REPORTED" else "GMAIL_READ_UNCONFIRMED", error?.message)
            assertEquals(1, reads)
        }
    }

    @Test fun invalidCompletedExtractionPreservesEarlierRecordsAndLaterThreads() = runBlocking {
        val list = list("message_first", "thread_111").apply {
            getJSONArray("messages").put(JSONObject().put("message_id", "message_second")
                .put("thread_id", "thread_222"))
        }
        val empty = JSONObject().put("omitted", 0).put("more", false).put("messages", JSONArray())
        val text = "I will send the file."
        for (bad in 1..2) {
            var calls = 0
            val result = PromiseScan.collect({ receipt(if (it == "in:sent") list else empty) }, { thread ->
                val id = if (thread == "thread_111") "message_first" else "message_second"
                receipt(JSONObject().put("thread_id", thread).put("omitted", 0)
                    .put("messages", JSONArray().put(message(id, text, "to"))))
            }, { prompt ->
                calls++
                if (calls == bad) "invalid JSON" else {
                    val id = if (prompt.contains("message_first")) "message_first" else "message_second"
                    """{"promises":[{"sourceMessageId":"$id","what":"$text","due":null,"evidenceQuote":"$text"}]}"""
                }
            }, 1)
            assertTrue(result.partial)
            assertEquals(2, calls)
            assertEquals(if (bad == 1) "message_second" else "message_first", result.records.single().sourceMessageId)
        }
    }

    @Test fun privateMailUsesOnlyTheExistingPrimaryProviderWhenItFails() = runBlocking {
        val fixture = JSONArray().put(JSONObject().put("role", "user").put("content", "synthetic masked mail"))
        var primaryCalls = 0
        var secondCompanyCalls = 0
        val primary = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                primaryCalls++
                assertEquals(fixture.toString(), messages.toString())
                assertEquals(0, tools.length())
                assertEquals("none", toolChoice)
                throw java.io.IOException("DeepSeek HTTP 402")
            }
        }
        val productionWrapper = GeminiFallbackProvider(primary, { secondCompanyCalls++; "{}" }, { true })
        val failure = runCatching {
            PromiseScan.extractionProvider(productionWrapper).complete(fixture, JSONArray(), "none")
        }.exceptionOrNull()
        assertEquals("DeepSeek HTTP 402", failure?.message)
        assertEquals(1, primaryCalls)
        assertEquals(0, secondCompanyCalls)
    }

    @Test fun scopedRecordIdsAreStableWithoutExposingTheConnectedAccountId() = runBlocking {
        val text = "I will send the list."
        val mail = JSONObject().put("thread_id", "thread_123").put("omitted", 0)
            .put("messages", JSONArray().put(message("message_sent", text, "to")))
        val empty = JSONObject().put("omitted", 0).put("more", false).put("messages", JSONArray())
        suspend fun scan(account: String) = PromiseScan.collect(
            { receipt(if (it == "in:sent") list("message_sent") else empty, account) },
            { receipt(mail, account) },
            {
                """{"promises":[{"sourceMessageId":"message_sent","what":"$text",
                    "due":null,"evidenceQuote":"$text"}]}"""
            }, 1
        ).records.single()
        val first = scan("account_A")
        val second = scan("account_B")
        assertEquals(first, scan("account_A"))
        assertNotEquals(first.id, second.id)
        assertNotEquals(first.sourceAccount, second.sourceAccount)
        assertTrue(first.sourceAccount.orEmpty().matches(Regex("[a-f0-9]{64}")))
        assertFalse(first.toString().contains("account_A"))
    }

    @Test fun onlyCompleteEligibleSourcesCanInformReconciliation() = runBlocking {
        val sent = list("message_sent")
        val empty = JSONObject().put("omitted", 0).put("more", false).put("messages", JSONArray())
        val base = message("message_sent", "I will send the draft.", "to")
        val unobserved = message("message_older", "I will send the report.", "from")
        val full = JSONObject().put("thread_id", "thread_123").put("omitted", 0)
            .put("messages", JSONArray().put(base).put(unobserved))
        suspend fun scan(extraction: String) = PromiseScan.collect(
            { receipt(if (it == "in:sent") sent else empty) }, { receipt(full) }, { extraction }, 1
        )
        val complete = scan("""{"promises":[]}""")
        assertEquals(setOf(ReviewedPromiseSource("thread_123", "message_sent")), complete.reviewed)
        assertTrue(complete.records.isEmpty())
        assertNotNull(complete.sourceAccount)
        val failed = scan("malformed")
        assertTrue(failed.partial)
        assertTrue(failed.reviewed.isEmpty())
        val fabricated = scan(
            """{"promises":[{"sourceMessageId":"message_sent","what":"Send the wrong file",
                "due":null,"evidenceQuote":"I will send the wrong file."}]}"""
        )
        assertTrue(fabricated.records.isEmpty())
        assertTrue(fabricated.partial)
        assertTrue(fabricated.reviewed.isEmpty())
    }

    private fun JSONObject.removeData(): String {
        remove("data")
        put("data_omitted", true)
        return put("slug", GmailReadSummary.THREAD_SLUG).toString()
    }

    @Test fun changedAccountAbortsTheScanBeforeAnyModelCall() = runBlocking {
        val error = runCatching {
            PromiseScan.collect({
                receipt(list("message_sent"), if (it == "in:sent") "account_fixture" else "different")
            }, { error("must not read") }, { error("must not call the model") }, 1)
        }.exceptionOrNull()
        assertEquals("GMAIL_ACCOUNT_CHANGED", error?.message)
    }
    @Test fun olderBatchUsesOnlyItsPinnedDirectionAndAccountForThreadEvidence() = runBlocking {
        val old = "message_older"
        val parent = "thread_older"
        val replayed = mutableListOf<Pair<String, String>>()
        val cursors = PromiseScan.Cursors("opaque_marker", null)
        val mode: suspend (String) -> PromiseScan.Collection = { listedAccount ->
            PromiseScan.collect(
                { error("A continuation must not restart either direction") },
                {
                    assertEquals(parent, it)
                    receipt(JSONObject().put("thread_id", parent).put("omitted", 0)
                        .put("messages", JSONArray().put(message(old, "I will send the draft.", "to"))))
                },
                { prompt ->
                    assertFalse(prompt.contains("opaque_marker"))
                    """{"promises":[{"sourceMessageId":"message_older","what":"Send the draft","due":null,
                        "evidenceQuote":"I will send the draft."}]}"""
                },
                now = 1, access = PromiseScan.CollectionAccess(nextPage = { query, cursor ->
                    replayed += query to cursor
                    receipt(list(old, parent), account = listedAccount)
                }, cursors = cursors, pinnedAccount = "account_fixture")
            )
        }
        val result = mode("account_fixture")
        assertEquals(listOf("in:sent" to "opaque_marker"), replayed)
        assertEquals(old, result.records.single().sourceMessageId)
        assertFalse(result.partial)
        assertFalse(checkNotNull(result.cursors).hasMore())
        val rejected = runCatching { mode("different_account") }.exceptionOrNull()
        assertEquals("GMAIL_ACCOUNT_CHANGED", rejected?.message)
    }

}
