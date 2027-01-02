package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.TurnCorrections
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeAnswerTest {
    private val a = "11111111-1111-4111-8111-111111111111"
    private val b = "22222222-2222-4222-8222-222222222222"
    private fun page(id: String, text: String) = ToolExecutionRecord(id, "read_web_page", true,
        JSONObject().put("success", true).put("sourceId", id).put("url", "https://x.example/$id").put("text", text)
            .toString())
    private val rent = page(a, "Beirut report. The average rent in Beirut reached 850 dollars in 2026. Demand for small flats grew strongly during the summer.")
    private val jobs = page(b,
        "The agency counted 1,240 open jobs in software. Employers asked mostly for cloud skills.")
    private fun checked(text: String, records: List<ToolExecutionRecord>) =
        (AnswerVerification.assemble(FreeAnswer.form(text, records), records, AnswerSourceFlow().sessionSources(
            records))
            as ChatAnswerAssembler.Outcome.Verified).result

    @Test fun talkIsTalkAndNothingIsAddedToIt() {
        val o = JSONObject(FreeAnswer.form("أهلاً! **كيفك** اليوم؟", emptyList()))
        assertEquals("أهلاً! **كيفك** اليوم؟", o.getString("answer"))
        assertEquals("chat", o.getString("mode"))
        assertNull("nothing was said about actions", AnswerEnvelopeParser.actionClaims(o.toString()))
    }

    @Test fun whatHeSaysInBracketsOrUnderAHeadingStaysHis() {
        listOf("[x] done, [ ] open", "Title\n===\nText below", "```json\n{\"a\":1}\n```\nThat is the file.",
            "{curly} start").forEach {
            assertEquals(it, JSONObject(FreeAnswer.form(it, emptyList())).getString("answer"))
        }
    }

    @Test fun aPageNumberIsEnoughAndEagleFindsTheSentence() {
        val r = checked("Rent in Beirut averaged 850 dollars in 2026 [1].\nThere are 1,240 open software jobs [2].",
            listOf(rent, jobs))
        assertEquals(listOf(a, b), r.validCitations.values.map { it.sourceId })
        assertTrue(r.validCitations.getValue(1).quote!!.contains("reached 850 dollars"))
        assertTrue(r.validCitations.getValue(2).quote!!.contains("counted 1,240 open jobs"))
        // Nearness is no proof: until someone judged it, it is not called supported.
        assertEquals(listOf("support_not_established"), r.segments.map { it.reason }.distinct())
    }

    @Test fun twoSentencesOfOnePageGetTheirOwnEvidence() {
        val r = checked("The average rent in Beirut reached 850 dollars in 2026 [1]. Demand for small flats grew " +
            "strongly during the summer [1].", listOf(rent))
        assertEquals(listOf(listOf(1), listOf(2)), r.segments.map { it.markers })
        assertEquals(listOf(CitedAnswerVerifier.Status.SUPPORTED), r.segments.map { it.status }.distinct())
    }

    @Test fun aPageNeverReadLeavesNoNumberBehind() {
        val r = checked("The average rent in Beirut reached 850 dollars in 2026 [1]. Taxes will rise [7].",
            listOf(rent))
        assertEquals("Taxes will rise.", r.segments[1].text.replace(" .", "."))
        assertTrue(r.segments[1].markers.isEmpty())
    }

    @Test fun theNotesAreForTheAppAndNotForHim() {
        val said = "تم ضبط التذكير.\n\n===\ndone: remind_at, save_to_file\napps: Gmail\ncurrent: yes"
        val o = FreeAnswer.form(said, emptyList())
        assertEquals("تم ضبط التذكير.", JSONObject(o).getString("answer"))
        assertEquals(listOf("remind_at", "save_to_file"), AnswerEnvelopeParser.actionClaims(o))
        assertEquals(listOf("gmail"), TurnCorrections.apps(o))
        assertTrue(TurnCorrections.current(o)); assertTrue(!TurnCorrections.unread(o))
    }

    @Test fun aSentenceInAnotherLanguageUsesTheQuoteGivenOrIsLookedFor() {
        val said = "الطلب على الشقق الصغيرة ازداد بقوة [1]."
        assertEquals(listOf(1), FreeAnswer.lost(said, listOf(rent)).map { it.page })
        val quote = "Demand for small flats grew strongly during the summer."
        assertTrue(FreeAnswer.lost("$said\n===\n[1] \"$quote\"", listOf(rent)).isEmpty())
        assertEquals(quote, checked("$said\n===\n[1] \"$quote\"", listOf(rent)).validCitations.getValue(1).quote)
        val found = FreeAnswer.form(said, listOf(rent), mapOf(FreeAnswer.lost(said, listOf(rent)).single() to quote))
        assertEquals(quote, JSONObject(found).getJSONArray("citations").getJSONObject(0).getString("quote"))
    }

    @Test fun theNumberShownBesideAPageIsItsPlaceAmongThePagesRead() {
        assertEquals("[2]", FreeAnswer.citeAs(jobs, listOf(rent, jobs))!!.getString(b))
        assertNull(FreeAnswer.citeAs(ToolExecutionRecord("s", "web_search", true, "{}"), listOf(rent)))
    }

    @Test fun theOldFormIsLeftAsItIs() {
        val form = """{"mode":"chat","answer":"x","citations":[]}"""
        assertEquals(form, FreeAnswer.form(form, listOf(rent)))
    }

    @Test fun anOlderListOfClaimsIsLeftAsItIsAndHisOwnListIsText() {
        val old = """[{"type":"fact","text":"500 units","quote":"500 units","sourceId":"a"}]"""
        assertEquals(old, FreeAnswer.form(old, listOf(rent)))
        assertTrue(FreeAnswer.isForm("```json\n$old\n```"))
        assertFalse(FreeAnswer.isForm("""[{"name":"bread","text":"2"}]"""))
        assertFalse(FreeAnswer.isForm("[1] first, [2] second"))
    }

    /** Dot's 98, 99 and 100: a long report keeps every reference, and each still leads to its own sentence. */
    @Test fun aReportWithMoreThanNinetyNineReferencesKeepsThemAll() {
        fun word(n: Int) = "w" + n.toString().map { 'a' + (it - '0') }.joinToString("")
        for (count in listOf(98, 99, 100, 130)) {
            val records = (1..count).map { page("%08d-1111-4111-8111-111111111111".format(it),
                "The harbour ${word(it)} was reopened in spring after long works.") }
            val result = checked((1..count).joinToString("\n\n") {
                "The harbour ${word(it)} was reopened in spring after long works [$it]." }, records)
            assertEquals(count, result.validCitations.size)
            assertEquals(count, result.segments.count { it.status == CitedAnswerVerifier.Status.SUPPORTED })
        }
    }

    /** Dot M4-01, M4-03. */
    @Test fun theParagraphsHeSeesAreTheOnesThatWereWritten() {
        val said = "First.\r\n\r\n- one\r\n- two\r\n===\r\ndone: remind_at"
        assertEquals("First.\n\n- one\n- two", JSONObject(FreeAnswer.form(said, emptyList())).getString("answer"))
    }

    /** Dot M4-05: a note of one letter is a note, not a part of the answer. */
    @Test fun aNoteOfOneLetterIsNotShownToHim() =
        assertEquals("It is 7.", JSONObject(FreeAnswer.form("It is 7.\n===\n[1] 7", emptyList())).getString("answer"))
}
