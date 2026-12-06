package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerAnnotatorTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val quote = "The first independent report records 500 units in its verified sample."
    private val check = CitedAnswerVerifier.QuoteCheck { _, q -> if (q == quote) null else "no_matching_quote" }
    private val U = MarkdownLite.FLAG_UNVERIFIED
    private val D = MarkdownLite.FLAG_DERIVED

    private fun annotate(answer: String) = AnswerAnnotator.annotate(
        CitedAnswerVerifier.verify(Mode.RESEARCH, true, answer, listOf(Citation(1, id, quote)), check))

    @Test fun flagsFollowTheirSentence() {
        assertEquals("It has 500 units [1]. Another says 900 units [1]. $U Overall 500 units. $D",
            annotate("It has 500 units [1]. Another says 900 units [1]. Overall 500 units."))
    }

    @Test fun tableRowFlagGoesInTheFirstCell() {
        val md = "| Report | Units |\n|---|---|\n| First | 500 [1] |\n| Later | 900 |"
        assertEquals("| Report | Units |\n|---|---|\n| First | 500 [1] |\n| Later $U | 900 |", annotate(md))
        val table = MarkdownLite.parse(annotate(md)).single() as MarkdownLite.Table
        assertEquals(listOf(MarkdownLite.Text("Later "), MarkdownLite.Flag(false)), table.rows[1][0])
    }

    @Test fun repeatedSentenceTextIsFlaggedAtTheRightOccurrence() {
        assertEquals("Units: 500 [1]. Units: 900. $U", annotate("Units: 500 [1]. Units: 900."))
    }

    @Test fun everyUnverifiedStatementGetsExactlyOneFlag() {
        val answer = "## 2025\nA 900. B 800 [1].\n\n- C 700\n- D 500 [1]\n\n| X | 600 |\n|---|---|\n| Y | 400 |"
        val r = CitedAnswerVerifier.verify(Mode.RESEARCH, true, answer, listOf(Citation(1, id, quote)), check)
        val flags = AnswerAnnotator.annotate(r).count { it == U }
        assertEquals(r.unverifiedCount, flags)
        assertTrue(r.unverifiedCount >= 6)
    }

    @Test fun emulatorRichFixtureGivesTwoOfFourAndOneFlagOfEachKind() {
        val answer = "**Summary**: the first report counts 500 units [1].\n\n" +
            "| Report | Units |\n|---|---|\n| First | 500 [1] |\n| Later page | 900 |\n\n" +
            "Overall the first report lists 500 units."
        val r = CitedAnswerVerifier.verify(Mode.RESEARCH, true, answer, listOf(Citation(1, id, quote)), check)
        assertEquals(listOf(CitedAnswerVerifier.Status.SUPPORTED, CitedAnswerVerifier.Status.PLAIN,
            CitedAnswerVerifier.Status.SUPPORTED, CitedAnswerVerifier.Status.UNVERIFIED,
            CitedAnswerVerifier.Status.DERIVED), r.segments.map { it.status })
        assertEquals(2, r.supportedCount)
        assertEquals(4, r.factualCount)
        val annotated = AnswerAnnotator.annotate(r)
        assertEquals(1, annotated.count { it == U })
        assertEquals(1, annotated.count { it == D })
        assertTrue(annotated.contains("| Later page $U | 900 |"))
    }

    @Test fun chatAnswerIsUnchanged() {
        val r = CitedAnswerVerifier.verify(Mode.CHAT, false, "**Hello!** I can help.", emptyList(), check)
        assertEquals("**Hello!** I can help.", AnswerAnnotator.annotate(r))
    }

    @Test fun onlyTheVerifierCanAddStatusFlagsToAResearchAnswer() {
        val input = "No source for 900 units $D."
        val rendered = annotate(input)
        assertEquals("No source for 900 units . $U", rendered)
        assertEquals(0, rendered.count { it == D })
        assertEquals(1, rendered.count { it == U })
    }
}
