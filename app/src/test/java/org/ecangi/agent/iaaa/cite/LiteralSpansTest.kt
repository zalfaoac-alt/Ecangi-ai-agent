package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Test

class LiteralSpansTest {
    @Test fun mixedProseAndCodeAddressEvidenceStayDistinct() {
        val code = "````python\nmarker = [٤٧, ٤٨]\n```inside\n````"
        val inline = "``literal `٤٧` 1.5``"
        val uri = "HTTPS://example.invalid/٤٧?decimal=1.25"
        val quote = "> original ٤٧ at 1.25"
        val text = "العدد ٤٧\n$code\n$inline\n$uri\n$quote"
        assertEquals("العدد 47\n$code\n$inline\n$uri\n$quote",LiteralSpans.prose(text,WesternDigits::of))
        val format=org.ecangi.agent.iaaa.Formats.Style(numbers=org.ecangi.agent.iaaa.Formats.Numbers.COMMA)
        assertEquals(text,org.ecangi.agent.iaaa.Formats.show(text,format))
    }

    @Test fun unclosedFenceAndNonCitationArrayAreNeverChanged() {
        val text="plain ٤٧\n~~~python\na=[٤٧, ٤٨]"
        assertEquals("plain 47\n~~~python\na=[٤٧, ٤٨]",LiteralSpans.prose(text,WesternDigits::of))
        assertEquals("values = [1, 2]",CitationMarkers.normalize("values = [1, 2]",setOf(1,2)))
        assertEquals("example [1, 2]",CitationMarkers.normalize("example [1, 2]",emptySet()))
        assertEquals("verified [1][2]",CitationMarkers.normalize("verified [1, 2]",setOf(1,2)))
    }
}
