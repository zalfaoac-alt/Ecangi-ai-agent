package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Result
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Segment
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.junit.Assert.*
import org.junit.Test

class RevisionRoundTest {
    private fun result(failing: Int, total: Int, mode: Mode = Mode.RESEARCH): Result =
        Result(mode, (1..total).map {
            Segment("Sentence $it.", if (it <= failing) Status.UNVERIFIED else Status.SUPPORTED,
                emptyList(), if (it <= failing) "number_not_in_quote" else null)
        }, emptyMap(), emptyMap())

    @Test fun chatNeedsNoRevision() {
        assertNull(RevisionRound.request(result(10, 10, Mode.CHAT)))
    }

    @Test fun belowThresholdNeedsNoRevision() {
        assertNull(RevisionRound.request(result(1, 20)))
    }

    @Test fun exactThresholdNeedsNoRevision() {
        assertNull(RevisionRound.request(result(1, 10)))
    }

    @Test fun moreThanTenPercentFailingIsRevised() {
        assertNotNull(RevisionRound.request(result(2, 10)))
    }

    @Test fun emptyFactsNeedNoRevision() {
        assertNull(RevisionRound.request(result(0, 0)))
    }

    @Test fun fiveFailuresAreListedWithReasons() {
        val message = requireNotNull(RevisionRound.request(result(5, 10)))
        assertEquals((1..5).map { "- Sentence $it. (reason: number_not_in_quote)" },
            message.lines().filter { it.startsWith("- ") })
        assertTrue(message.endsWith("For each claim, use a complete verbatim passage from a page read in this request only when it directly expresses the claim. Keep translations and paraphrases in the requested language, distinguish them from direct quotes, and state when the claim is not verified. Answer with the same JSON envelope."))
    }

    @Test fun twentyFailuresAreCappedAtTwelve() {
        val message = requireNotNull(RevisionRound.request(result(20, 20)))
        assertEquals((1..12).map { "- Sentence $it. (reason: number_not_in_quote)" },
            message.lines().filter { it.startsWith("- ") })
    }

    @Test fun plainAndDerivedAreNotFailures() {
        val segments = listOf(
            Segment("Plain.", Status.PLAIN, emptyList(), null),
            Segment("Derived.", Status.DERIVED, emptyList(), "derived_from_cited"),
            Segment("Missing.", Status.UNVERIFIED, emptyList(), "uncited_number")
        )
        val message = requireNotNull(RevisionRound.request(Result(Mode.RESEARCH, segments, emptyMap(), emptyMap())))
        assertEquals(listOf("- Missing. (reason: uncited_number)"), message.lines().filter { it.startsWith("- ") })
    }

    @Test fun shortQuoteGetsSpecificRepairInstruction() {
        val segments = listOf(
            Segment("Population 4,920,100.", Status.UNVERIFIED, emptyList(), "quote_too_short"),
            Segment("Another figure.", Status.UNVERIFIED, emptyList(), "number_not_in_quote")
        )
        val message = requireNotNull(RevisionRound.request(Result(Mode.RESEARCH, segments, emptyMap(), emptyMap())))
        assertEquals(listOf(
            "- Population 4,920,100. (reason: quote too short: show the complete relevant passage from the source)",
            "- Another figure. (reason: number_not_in_quote)"
        ), message.lines().filter { it.startsWith("- ") })
    }
}
