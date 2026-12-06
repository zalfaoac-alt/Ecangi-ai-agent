package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.junit.Assert.assertEquals
import org.junit.Test

class QuoteFinancialMetricTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private fun verify(claim: String, vararg excerpts: String): CitedAnswerVerifier.Segment {
        val source = excerpts.joinToString("\n\n")
        val blocks = VerbatimPassageProof.blocks(source)
        val check = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String): String? =
                if (sourceId == id && source.contains(quote)) null else "no_matching_quote"

            override fun provesVerbatimStatement(sourceId: String, originalQuote: String, assertion: String) =
                sourceId == id && VerbatimPassageProof.matches(blocks, originalQuote, assertion)
        }
        return CitedAnswerVerifier.verify(Mode.RESEARCH, true, claim,
            excerpts.mapIndexed { n, quote -> Citation(n + 1, id, quote) }, check, emptySet()).segments.single()
    }

    @Test fun arabicProfitCannotBorrowAnIdenticalRevenueAmount() {
        val answer = verify("بلغت الأرباح 10 ملايين دولار [1].", "بلغت الإيرادات 10 ملايين دولار.")
        assertEquals(Status.UNVERIFIED, answer.status)
        assertEquals("quote_financial_metric_conflict", answer.reason)
    }

    @Test fun englishRevenueCannotBorrowAnIdenticalFrenchProfitAmount() {
        val answer = verify("Revenue was 10 million dollars [1].", "Les bénéfices ont atteint 10 millions de dollars.")
        assertEquals(Status.UNVERIFIED, answer.status)
    }

    @Test fun mentioningProfitsWithoutProvidingTheirAmountDoesNotRescueTheRevenueFigure() {
        val answer = verify("Profit was 10 million dollars [1] [2].",
            "Revenue was 10 million dollars.", "Profits were not disclosed.")
        assertEquals(Status.UNVERIFIED, answer.status)
    }

    @Test fun aSeparateExactProfitPassageCanBeMatchedWithoutBorrowingRevenue() {
        val answer = verify("Profit was 10 million dollars [2].",
            "Revenue was 10 million dollars.", "Profit was 10 million dollars.")
        assertEquals(Status.SUPPORTED, answer.status)
    }

    @Test fun anExactYearAndMetricCanBeMatchedWithoutTreatingTheYearAsAnAmount() {
        val answer = verify("In 2025 profit was 10 million dollars [2].",
            "In 2025 revenue was 30 million dollars.", "In 2025 profit was 10 million dollars.")
        assertEquals(Status.SUPPORTED, answer.status)
    }

    @Test fun matchingFrenchAndArabicRevenueNumbersDoNotProveATranslation() {
        val answer = verify("بلغت الإيرادات 10 ملايين دولار [1].", "Le chiffre d’affaires a atteint 10 millions de dollars.")
        assertEquals(Status.UNVERIFIED, answer.status)
    }
}
