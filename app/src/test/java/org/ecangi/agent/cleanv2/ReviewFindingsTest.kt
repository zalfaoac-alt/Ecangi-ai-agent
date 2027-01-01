package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The findings as the chat's own reviewer sends them: through ChatTurn.review, from the turn's records alone. */
class ReviewFindingsTest {
    private val a = "1b0e7f0c-7a30-4f0e-9d3b-2f4c1a9e5d11"
    private val b = "2b0e7f0c-7a30-4f0e-9d3b-2f4c1a9e5d12"
    private val fact = "The regional water plant serves 63,000 homes in the northern district."
    private fun page(id: String, url: String, text: String) = ToolExecutionRecord(id, "read_web_page", true,
        JSONObject().put("success", true).put("sourceId", id).put("url", url).put("text", text).toString())
    private fun envelope(answer: String, quote: String) = JSONObject().put("mode", "research").put("answer", answer)
        .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", a).put("quote", quote))).toString()

    @Test fun aBackedAnswerIsSentBackWhenAnotherPageDisagrees() {
        val other = "The regional water plant serves 48,000 homes in the northern district."
        val asked = ChatTurn.review(envelope("$fact [1]", fact),
            listOf(page(a, "https://plant.example/", fact), page(b, "https://daily.example/", other)))!!
        assertTrue(asked.contains(other))
        assertTrue(asked.contains("give both figures"))
        assertTrue(asked.contains("Pages read in this request"))
    }

    @Test fun aBackedAnswerInItsOwnLengthIsNotSentBack() {
        assertNull(ChatTurn.review(envelope("$fact [1]", fact), listOf(page(a, "https://plant.example/", fact),
            page(b, "https://daily.example/", "The weather stays dry until Friday."))))
    }

    @Test fun aLongCopyIsSentBackEvenWhenEveryWordIsBacked() {
        val passage = (0 until 70).joinToString(" ") { "term" + "abcdefghij"[it % 10] + "klmnopqrst"[it / 10] } + "."
        assertTrue(ChatTurn.review(envelope("$passage [1]", passage),
            listOf(page(a, "https://author.example/", passage)))!!.contains("in your own words"))
    }
}
