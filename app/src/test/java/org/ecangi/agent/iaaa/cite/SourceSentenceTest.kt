package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** SRC-R01, from the model's reply to the label he sees: a quote counts only as whole words within its whole sentence.
 * */
class SourceSentenceTest {
    private fun answered(page: String, claim: String, quote: String): CitedAnswerVerifier.Result {
        val reply = JSONObject().put("mode", "research").put("answer", "$claim [1]").put("citations",
            JSONArray().put(JSONObject().put("n", 1).put("sourceId", "s").put("quote", quote))).toString()
        return (AnswerVerification.assemble(reply, emptyList(), mapOf("s" to page), expectResearch = true)
            as ChatAnswerAssembler.Outcome.Verified).result
    }
    private fun status(page: String, claim: String, quote: String) =
        answered(page, claim, quote).segments.first().status

    @Test fun aCutQuoteNeverSupportsWhatThePageDoesNotSay() {
        listOf(
            Triple("The requested funding amount is 10000 dollars.", "The requested funding amount is 1000.",
            "The requested funding amount is 1000"),
            Triple("The average yearly growth was 12.75 percent.", "The average yearly growth was 12.",
            "The average yearly growth was 12"),
            Triple("The yearly change in revenue was -4500 dollars.", "4500 dollars.", "4500 dollars."),
            Triple("The requested grant is officially approved only after independent review.",
            "The requested grant is officially approved.",
                "The requested grant is officially approved"),
            Triple("If the board agrees, the requested grant is approved this year.",
            "The requested grant is approved this year.",
                "the requested grant is approved this year."),
            Triple("The grant was approved by the U.S. only after a long review.", "The grant was approved by the U.S.",
            "The grant was approved by the U.S."),
            Triple("The requested grant is officially approved\nonly after independent review.",
            "The requested grant is officially approved.",
                "The requested grant is officially approved"),
            Triple("تمت الموافقة على المنحة المطلوبة بشرط مراجعة مستقلة.", "تمت الموافقة على المنحة المطلوبة.",
            "تمت الموافقة على المنحة المطلوبة"),
            Triple("قرّر المجلس في جلسته الأخيرة الموافقة على المنحة المطلوبة\nبشرط مراجعة مستقلة.",
                "قرّر المجلس في جلسته الأخيرة الموافقة على المنحة المطلوبة.",
                "قرّر المجلس في جلسته الأخيرة الموافقة على المنحة المطلوبة"),
            Triple("La subvention demandée est approuvée sous réserve d’un examen.",
            "La subvention demandée est approuvée.",
                "La subvention demandée est approuvée")
        ).forEach { (page, claim, quote) -> assertNotEquals(page, Status.SUPPORTED, status(page, claim, quote)) }
    }

    @Test fun aWholeSentenceStillSupportsWhereverItStands() {
        val said = "The requested grant is officially approved."
        listOf(said, "Decision of the board. $said Payment follows in May.", "Notice\n$said\nPayment follows in May.",
            "Notice\n\nThe requested grant is officially approved\n\nPayment follows").forEach {
            assertEquals(it, Status.SUPPORTED, status(it, said, said.removeSuffix(".")))
        }
        val arabic = "تمت الموافقة على المنحة المطلوبة."
        assertEquals(Status.SUPPORTED, status("قرار المجلس. $arabic يبدأ الدفع في أيار.", arabic, arabic))
    }

    @Test fun heSeesTheSentenceAsThePageHasIt() {
        val page = "Notice. The grant is approved only after independent review. Payment follows in May."
        val shown = answered(page, "The grant is approved.",
            "The grant is approved only").validCitations.getValue(1).quote
        assertEquals("The grant is approved only after independent review.", shown)
    }

    @Test fun aNumberOrAWordIsNeverQuotedInPart() {
        val checker = SourceSupportChecker()
        fun reason(page: String, quote: String) = checker.checkLiteralQuote("s", quote, mapOf("s" to page)).reason
        assertEquals("quote_cut", reason("The total paid last year was 1,250,000 pounds.",
            "The total paid last year was 1,250"))
        assertEquals("quote_cut", reason("The result was 1000 in all the trials made.", "000 in all the trials made."))
        assertEquals("quote_cut", reason("Uncertain results were found in the trials.",
            "certain results were found in the trials."))
        assertNull(reason("Between 2010-2015 the total number doubled twice.", "2015 the total number doubled twice."))
        assertNull("a whole one further on is found",
            reason("It was 10000 dollars in May. In June it was 1000 dollars in all.", "it was 1000 dollars in all."))
    }

    /** A long line without any sentence end is widened, never refused, and never taken for a whole sentence. */
    @Test fun aPageWithoutSentenceEndsIsOnlyWidened() {
        val page = (1..400).joinToString(" ") { "Word$it" }
        val quote = "Word200 Word201 Word202 Word203"
        val shown = SourceSupportChecker().sentencesOf(page, quote)!!
        assertEquals(true, quote in shown && shown in page && shown.length in 500..900)
        assertEquals("whole words", true, shown.split(' ').all { it in page.split(' ') })
        assertNotEquals(Status.SUPPORTED, status(page, "$quote.", quote))
    }

    @Test fun aSmallLetterAfterAStopGoesOn() = assertEquals(
        listOf("Approved by the U.S. only after review.", "Paid in May."),
        SourceSentence.split("Approved by the U.S. only after review. Paid in May."))
}
