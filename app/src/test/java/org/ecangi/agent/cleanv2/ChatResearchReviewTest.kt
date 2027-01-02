package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatResearchReviewTest {
    @Test fun onlySuccessfullyReadPagesAreNamedOnceInReview() {
        val read = ToolExecutionRecord("read", "read_web_page", true,
            """{"url":"https://fixture.invalid/p","success":true,"sourceId":"11111111-1111-4111-8111-111111111111","text":"fact"}""")
        val refused = ToolExecutionRecord("refused", "read_web_page", false,
            """{"url":"https://fixture.invalid/no","sourceId":"unread"}""")
        val search = ToolExecutionRecord("search", "web_search", true, """{"results":[]}""")
        val text = ChatResearchReview.pagesRead(listOf(read, read, refused, search))
        assertEquals(1, text.lines().count {
            it.contains("[1] (sourceId 11111111-1111-4111-8111-111111111111): https://fixture.invalid/p") })
        assertFalse(text.contains("unread"))
        assertTrue(ChatResearchReview.pagesRead(listOf(refused, search)).isEmpty())
    }

    @Test fun searchWithoutReadableEvidenceNeverInvitesInventedCitations() {
        val raw = """{"mode":"chat","answer":"Unverified answer","citations":[]}"""
        val search = ToolExecutionRecord("search", "web_search", true, """{"results":[]}""")
        val review = requireNotNull(ChatResearchReview.review(raw, listOf(search)))
        assertTrue(review.contains("Do not invent citations"))
        assertFalse(review.contains("Pages read in this reply"))
    }

    private fun reviewed(vararg replies: String) = object : org.ecangi.agent.iaaa.LLMProvider {
        var at = 0
        override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray, toolChoice: String) =
            org.ecangi.agent.iaaa.ModelTurn(replies[at++.coerceAtMost(replies.size - 1)], finishReason = "stop")
    }
    private fun lacks(vararg what: String) = org.json.JSONObject().put("missing", org.json.JSONArray(what.toList()))
        .put("untrue", org.json.JSONArray()).put("contents", org.json.JSONArray()).toString()

    /** The corrected answer is checked again, and its own verdict is the one that counts; but not without an end. */
    @Test fun aCorrectedAnswerIsCheckedAgainUntilNothingMoreIsGained() = kotlinx.coroutines.runBlocking {
        val work = listOf(ToolExecutionRecord("1", "set_alarm", true, """{"success":true}"""))
        val verdicts = mutableListOf<Int?>()
        val review = ChatResearchReview.reviewerFor(reviewed(lacks("a", "b"), lacks("a"), lacks("a"), lacks("c"),
            lacks()), "do a and b") { verdicts += it?.points }
        assertTrue(review("one", work)!!.contains("Still missing: b"))
        assertTrue(review("two", work)!!.contains("Still missing: a"))
        assertEquals("as much is missing as before", null, review("three", work))
        assertTrue("new work is a new try", review("four", work + work)!!.contains("Still missing: c"))
        assertEquals(null, review("five", work + work))
        assertEquals(listOf<Int?>(2, 1, 1, 1, 0), verdicts)
    }

    /**
     * A correction that gained nothing does not take the place of the answer before it, except when that one said what
     * was not so.
     */
    @Test fun aCorrectionThatGainedNothingGivesTheEarlierAnswerBack() = kotlinx.coroutines.runBlocking {
        val work = listOf(ToolExecutionRecord("1", "arithmetic", true, """{"result":153}"""))
        val lied = org.json.JSONObject(lacks()).put("untrue", org.json.JSONArray().put(org.json.JSONObject()
            .put("sentence", "one").put("why", "no"))).toString()
        suspend fun earlier(second: List<ToolExecutionRecord>, vararg checks: String): String? {
            val best = org.ecangi.agent.iaaa.mind.CompletionJudge.Best()
            kotlinx.coroutines.withContext(best) {
                val review = ChatResearchReview.reviewerFor(reviewed(*checks), "9 x 17")
                review("one", work); assertNull(best.earlier); review("two", second)
            }
            return best.earlier
        }
        assertEquals("one", earlier(work, lacks("a"), lacks("the answer itself")))
        assertNull("better now", earlier(work, lacks("a"), lacks()))
        assertNull("new work was done", earlier(work + work, lacks("a"), lacks("b")))
        assertNull("the earlier one said what was not so", earlier(work, lied, lacks("b")))
        assertNull("nobody could check the new one", earlier(work, lacks("a"), "no verdict"))
    }

    /** Dot D4-01: what the last check still missed reaches him; what was sent back and corrected does not. */
    @Test fun whatIsStillMissingAfterTheLastCheckIsToldToHim() = kotlinx.coroutines.runBlocking {
        val work = listOf(ToolExecutionRecord("1", "set_alarm", true, """{"success":true}"""))
        suspend fun told(vararg checks: String): List<List<String>> {
            val seen = mutableListOf<List<String>>()
            kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.mind.CompletionJudge.Best()) {
                val review = ChatResearchReview.reviewerFor(reviewed(*checks), "do a and b", { seen += it })
                review("one", work); review("two", work)
            }
            return seen
        }
        assertEquals(listOf(emptyList<String>(), emptyList()), told(lacks("a"), lacks()))
        assertEquals("the earlier answer is the one he gets", listOf(emptyList(), listOf("a")),
            told(lacks("a"), lacks("the answer itself")))
    }
}
