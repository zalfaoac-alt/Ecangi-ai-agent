package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.junit.Assert.assertEquals
import org.junit.Test

class QuoteFinancialMetricTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private fun verify(claim: String, vararg excerpts: String): CitedAnswerVerifier.Segment {
        val source = excerpts.joinToString(" ")
        val check = CitedAnswerVerifier.QuoteCheck { candidate, quote ->
            if (candidate == id && source.contains(quote)) null else "no_matching_quote"
        }
        return CitedAnswerVerifier.verify(Mode.RESEARCH, true, claim,
            excerpts.mapIndexed { n, quote -> Citation(n + 1, id, quote) }, check.withAssessment(),
            emptySet()).segments.single()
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

    @Test fun aSeparateProfitFigureForTheSameAmountRemainsSupported() {
        val answer = verify("Profit was 10 million dollars [1] [2].",
            "Revenue was 10 million dollars.", "Profit was 10 million dollars.")
        assertEquals(Status.SUPPORTED, answer.status)
    }

    @Test fun aSharedCalendarYearIsNotAConflictingAmount() {
        val answer = verify("In 2025 profit was 10 million dollars [1] [2].",
            "In 2025 revenue was 30 million dollars.", "Profit was 10 million dollars.")
        assertEquals(Status.SUPPORTED, answer.status)
    }

    @Test fun supportedFrenchToArabicRevenueTranslationRemainsSupported() {
        val answer = verify("بلغت الإيرادات 10 ملايين دولار [1].",
            "Le chiffre d’affaires a atteint 10 millions de dollars.")
        assertEquals(Status.SUPPORTED, answer.status)
    }
}
