package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PromiseScanRecoveryTest {
    @Test fun unavailableProjectionInSealedMiddleThreadPreservesTheTwoOtherThreads() = runBlocking {
        for (order in listOf(listOf("a", "b", "c"), listOf("c", "b", "a"))) {
            val fixture = Fixture(order)
            val result = fixture.scan { id, _, receipt ->
                if (id == "b") {
                    val unavailable = GmailReadSummary.compactThread(JSONObject().put("id", "thread_b"), true)
                    assertTrue(unavailable.getBoolean("thread_data_unavailable"))
                    receipt.put("data", unavailable)
                }
            }
            val good = order.filterNot { it == "b" }
            assertTrue(result.partial)
            assertEquals(order, fixture.reads)
            assertEquals(good, fixture.calls)
            assertEquals(good.map { "message_$it" }, result.records.map { it.sourceMessageId })
            assertEquals(good.map { ReviewedPromiseSource("thread_$it", "message_$it") }.toSet(), result.reviewed)
        }
    }

    @Test fun oneUnavailableListSidePreservesTheVerifiedSide() = runBlocking {
        val fixture = Fixture(listOf("a"))
        val result = fixture.scan(omitInbox = true)
        assertTrue(result.partial)
        assertEquals(listOf("a"), fixture.reads)
        assertEquals(listOf("message_a"), result.records.map { it.sourceMessageId })
    }

    @Test fun incompleteProjectionCannotHideInvalidReceiptsOrUnboundMessages() = runBlocking {
        val problems: Map<String, (JSONArray, JSONObject) -> Unit> = mapOf(
            "GMAIL_ACCOUNT_CHANGED" to { _, outer -> outer.put("promise_account", "foreign_account") },
            "GMAIL_THREAD_MISMATCH" to { _, outer ->
                outer.getJSONObject("data").put("thread_id", "thread_other").put("thread_data_unavailable", true)
            },
            "GMAIL_RECEIPT_MISMATCH" to { _, outer -> outer.put("toolkit", "foreign") },
            "GMAIL_CHARGE_REPORTED" to { _, outer -> outer.put("instant_charge", JSONObject()) },
            "GMAIL_READ_UNCONFIRMED" to { _, outer -> outer.put("result_type", "OUTCOME_UNKNOWN") },
            "GMAIL_THREAD_MISSING_MESSAGE" to { rows, _ -> rows.remove(0) },
            "GMAIL_THREAD_DUPLICATE_MESSAGE" to { rows, _ -> rows.put(rows.getJSONObject(0)) }
        )
        for ((expected, mutate) in problems) {
            val fixture = Fixture()
            val thrown = runCatching {
                fixture.scan { id, rows, outer ->
                    if (id == "b") mutate(rows, outer)
                }
            }.exceptionOrNull()
            assertEquals(expected, thrown?.message)
            assertEquals(listOf("a", "b"), fixture.reads)
            assertEquals(listOf("a"), fixture.calls)
        }
    }

    @Test fun cancellationAndUnclassifiedProviderFailuresStopInsteadOfSpendingOnAnotherThread() = runBlocking {
        val failures = listOf(
            CancellationException("STOPPED_BY_OWNER"),
            IOException("unknown outcome"),
            JSONException("no evidence of successful or accounted call"),
            SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "budget reached"),
            SecurityException("permission revoked"),
            IllegalStateException("key unavailable")
        )
        for (failure in failures) {
            val fixture = Fixture()
            val thrown = runCatching { fixture.scan(modelFailure = failure) }.exceptionOrNull()
            val expected = when (failure) {
                is CancellationException -> "STOPPED_BY_OWNER"
                is SpendMeter.BudgetReached -> "budget reached"   // he reads that it waits for his budget
                else -> "PROMISE_MODEL_UNAVAILABLE"
            }
            assertEquals(expected, thrown?.message)
            assertEquals(listOf("a", "b"), fixture.reads)
            assertEquals(listOf("a", "b"), fixture.calls)
        }
    }

    private class Fixture(private val order: List<String> = listOf("a", "b", "c")) {
        val reads = mutableListOf<String>()
        val calls = mutableListOf<String>()

        suspend fun scan(
            omitInbox: Boolean = false,
            modelFailure: Exception? = null,
            change: (String, JSONArray, JSONObject) -> Unit = { _, _, _ -> }
        ) = PromiseScan.collect({ query ->
            val ids = if (query == "in:sent") order else emptyList()
            val messages = JSONArray(ids.map { row(it) })
            val data = JSONObject().put("messages", messages).put("omitted", 0).put("more", false)
            receipt(data, GmailReadSummary.SLUG).apply {
                if (omitInbox && query != "in:sent") { remove("data"); put("data_omitted", true) }
            }.toString()
        }, { thread ->
            val id = thread.removePrefix("thread_")
            reads += id
            val peer = JSONObject().put("name", "Fixture").put("address", "fixture@example.test")
            val mail = row(id).put("untrusted_body", TEXT).put("promise_identity", JSONObject().put("to", peer))
            val rows = JSONArray().put(mail)
            val data = JSONObject().put("thread_id", thread).put("omitted", 0).put("messages", rows)
            receipt(data, GmailReadSummary.THREAD_SLUG).also { change(id, rows, it) }.toString()
        }, { prompt ->
            val id = order.single { prompt.contains("\"message_$it\"") }
            calls += id
            if (id == "b" && modelFailure != null) throw modelFailure
            """{"promises":[{"sourceMessageId":"message_$id","what":"$TEXT","due":null,"evidenceQuote":"$TEXT"}]}"""
        }, 1)

        private fun row(id: String) = JSONObject().put("message_id", "message_$id").put("thread_id", "thread_$id")

        private fun receipt(data: JSONObject, slug: String) = JSONObject().put("toolkit", "gmail").put("slug", slug)
            .put("read_only", true).put("success", true).put("result_type", "completed")
            .put("promise_account", "account_fixture").put("data", data)
    }

    private companion object {
        const val TEXT = "I will send the file."
    }
}
