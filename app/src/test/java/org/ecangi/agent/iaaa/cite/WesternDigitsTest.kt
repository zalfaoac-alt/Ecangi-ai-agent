package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class WesternDigitsTest {
    @Test fun arabicAndPersianDigitsBecomeWestern() {
        assertEquals("في 15 كانون الثاني 2027 الساعة 9:30", WesternDigits.of("في ١٥ كانون الثاني ٢٠٢٧ الساعة ٩:٣٠"))
        assertEquals("3,200.5 و47", WesternDigits.of("٣٬٢٠٠٫٥ و۴۷"))
    }

    @Test fun otherTextIsNotTouched() {
        val text = "Eagle 2.0 يعمل، نعم"
        assertSame(text, WesternDigits.of(text))
    }

    @Test fun theAnswerChangesButTheQuotedEvidenceDoesNot() {
        val raw = """{"mode":"research","answer":"العدد ٤٧ [1]","citations":[{"n":1,"sourceId":"s","quote":"العدد ٤٧"}]}"""
        val parsed = (AnswerEnvelopeParser.parse(raw) as AnswerEnvelopeParser.Parsed.Ok).envelope
        assertEquals("العدد 47 [1]", parsed.answer)
        assertEquals("العدد ٤٧", parsed.citations.single().quote)
    }
}
