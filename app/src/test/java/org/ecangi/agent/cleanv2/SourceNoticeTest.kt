package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceNoticeTest {
    private val id = "0b0e7f0c-7a30-4f0e-9d3b-2f4c1a9e5d10"
    private val passage = (0 until 70).joinToString(" ") {
        "term" + "abcdefghij"[it % 10] + "klmnopqrst"[it / 10] } + "."
    private fun page(text: String) = ToolExecutionRecord("p", "read_web_page", true,
        JSONObject().put("success", true).put("sourceId", id).put("url", "https://www.author.example/essay").put("text",
        text).toString())
    private fun envelope(answer: String, quote: String) = JSONObject().put("mode", "research").put("answer", answer)
        .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", id).put("quote", quote))).toString()
    private fun reply(raw: String, vararg records: ToolExecutionRecord, question: String = "Summarise the essay") =
        ChatTurn.reply(AgentAnswer(raw, records.toList(), 1), AnswerSourceFlow(), { it }, question)
    private val recall = ToolExecutionRecord("m", "recall", true, """{"status":"ok","outcome":"FOUND","entries":[{"key":"k","value":"v"}]}""")

    @Test fun aLongCopyThatStayedIsSaidInTheOwnersLanguageAndSurvivesARestart() {
        val r = reply(envelope("$passage [1]", passage), page(passage))
        assertTrue(r.message.content.endsWith(
            "This answer repeats a long passage word for word from author.example; it belongs to its author."))
        assertTrue(VerificationCodec.decode(r.message.verification)!!.answer.contains("from author.example"))
        assertTrue(reply(envelope("$passage [1]", passage), page(passage),
            question = "لخّص المقال").message.content.contains("وحقوقه لصاحبه"))
        assertTrue(reply(envelope("$passage [1]", passage), page(passage),
            question = "Quel est le résumé de cet article ?").message.content.contains("son auteur"))
    }

    @Test fun aShortQuotationCarriesNoNotice() {
        val quote = "The author argues that small libraries outlive the large ones."
        val r = reply(envelope("$quote [1]", quote), page("$quote $passage"))
        assertFalse(r.message.content.contains("word for word"))
        assertFalse(r.cited!!.usedPrivate)
    }

    @Test fun privateMaterialBesidePublishedPagesIsMarkedAndKept() {
        val quote = "The author argues that small libraries outlive the large ones."
        val raw = envelope("$quote [1]", quote)
        val r = reply(raw, page(quote), recall)
        assertTrue(r.cited!!.usedPrivate)
        assertTrue(VerificationCodec.decode(r.message.verification)!!.usedPrivate)
        assertTrue(reply(raw, page(quote), ToolExecutionRecord("c", "composio_execute", true, """{"success":true}""")).cited!!.usedPrivate)
    }

    @Test fun emptyMemoryFailedReadsAndPublicToolsAreNotPrivateMaterial() {
        val quote = "The author argues that small libraries outlive the large ones."
        val raw = envelope("$quote [1]", quote)
        val none = listOf(ToolExecutionRecord("m", "recall", true, """{"status":"ok","entries":[],"related":[]}"""),
            ToolExecutionRecord("c", "composio_execute", false, "{}"),
            ToolExecutionRecord("w", "web_search", true, "{}"))
        none.forEach { assertFalse(it.name, reply(raw, page(quote), it).cited!!.usedPrivate) }
        val old = JSONObject(reply(raw, page(quote)).message.verification!!)
        assertFalse(old.has("usedPrivate"))
        assertEquals(false, VerificationCodec.decode(old.toString())!!.usedPrivate)
    }

    @Test fun anAnswerFromHisMemoryAloneKeepsItsOwnLabel() {
        val r = reply("""{"mode":"chat","answer":"Your dentist is Rana.","citations":[]}""", recall)
        assertFalse(r.cited!!.usedPrivate)
        assertEquals("en", r.cited!!.memorySourceLanguage)
    }
}
