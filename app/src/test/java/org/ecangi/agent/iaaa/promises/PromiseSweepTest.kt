package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromiseSweepTest {
    private fun receipt(data: JSONObject) = JSONObject().put("success", true).put("read_only", true)
        .put("promise_account", "account_fixture").put("data", data).put("toolkit", "gmail")
        .put("slug", if (data.has("thread_id")) GmailReadSummary.THREAD_SLUG else GmailReadSummary.SLUG)
        .put("result_type", "completed").toString()

    private val listed = JSONObject().put("omitted", 0).put("more", false).put("messages", JSONArray()
        .put(JSONObject().put("message_id", "message_one").put("thread_id", "thread_one")))
    private val nothing = JSONObject().put("omitted", 0).put("more", false).put("messages", JSONArray())
    private val thread = JSONObject().put("thread_id", "thread_one").put("omitted", 0).put("messages", JSONArray()
        .put(JSONObject().put("message_id", "message_one").put("untrusted_body", "I will send the draft.")
            .put("promise_identity", JSONObject()
                .put("to", JSONObject().put("name", "Dana").put("address", "dana@example.test")))))

    private fun collect(sweep: PromiseSweep, asked: () -> Unit) = runBlocking {
        val queries = mutableListOf<String>()
        PromiseScan.collect({ queries += it; receipt(if (it.startsWith("in:sent")) listed else nothing) },
            { receipt(thread) }, { asked(); """{"promises":[]}""" }, 1,
            PromiseScan.CollectionAccess(sweep = sweep))
        queries
    }

    @Test fun theStretchOfTimeIsPartOfBothSearches() {
        val queries = collect(PromiseSweep(" after:1 before:2")) {}
        assertEquals(2, queries.size)
        assertTrue(queries.all { it.endsWith(" after:1 before:2") })
        assertEquals("in:sent", collect(PromiseSweep()) {}.first())
    }

    @Test fun aKnownConversationIsNotAskedAboutAgainAndANewOneIsHandedOver() {
        var questions = 0
        val seen = mutableListOf<String>()
        val sweep = PromiseSweep(seen = { id, messages -> seen += id + ":" + messages.single().id })
        collect(sweep) { questions++ }
        assertEquals(1, questions)
        assertEquals(listOf("thread_one:message_one"), seen)
        collect(PromiseSweep(known = { id, ids -> id == "thread_one" && ids == setOf("message_one") })) { questions++ }
        assertEquals(1, questions)
    }
}
