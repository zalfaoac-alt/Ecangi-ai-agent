package org.ecangi.agent.audit

import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser.Parsed
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dot's witnesses on 63accf68 for communication (COM-R01), with Dot's own values. The first three were red there. */
class DotComWitnessTest {
    private fun parse(raw: String) = AnswerEnvelopeParser.parse(raw)

    @Test fun structuredObjectCannotBeCoercedIntoProse() =
        assertTrue(parse("""{"mode":"chat","answer":{"internal":"synthetic"},"citations":[]}""") is Parsed.Invalid)

    @Test fun trailingSecondObjectCannotBeSilentlyIgnored() =
        assertTrue(parse("""{"mode":"chat","answer":"First fixture","citations":[]} """ +
            """{"mode":"chat","answer":"Second fixture","citations":[]}""") is Parsed.Invalid)

    @Test fun fractionalCitationIdCannotBeSilentlyRoundedToExistingMarker() =
        assertTrue(parse("""{"mode":"research","answer":"Fixture [1]","citations":""" +
            """[{"n":1.9,"sourceId":"fixture","quote":"fixture quote"}]}""") is Parsed.Invalid)

    @Test fun validSingleObjectStillParses() =
        assertTrue(parse("""{"mode":"chat","answer":"Fixture answer","citations":[]}""") is Parsed.Ok)
}
