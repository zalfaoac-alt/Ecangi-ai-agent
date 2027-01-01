package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlagNoteTest {
    private val flagged = "Pay 780. ${MarkdownLite.FLAG_UNVERIFIED} Later 900. ${MarkdownLite.FLAG_UNVERIFIED}"

    @Test fun glyphOnlyFlagsCarryNoWords() {
        val inlines = MarkdownLite.parse(flagged).filterIsInstance<MarkdownLite.Paragraph>().single().inlines
        val laid = layoutInlines(inlines, "Not verified", "from sources", glyphOnly = true)
        assertTrue(laid.text.contains("⚠"))
        assertTrue(!laid.text.contains("Not verified"))
        assertEquals(2, laid.runs.count { it.kind == RunKind.UNVERIFIED })
    }

    @Test fun flagTextHasTheFourForms() {
        assertEquals("⚠ N", FlagNote.text(MarkdownLite.Flag(false), "N", "D", false))
        assertEquals("⚠", FlagNote.text(MarkdownLite.Flag(false), "N", "D", true))
        assertEquals("↑ D", FlagNote.text(MarkdownLite.Flag(true), "N", "D", false))
        assertEquals("↑", FlagNote.text(MarkdownLite.Flag(true), "N", "D", true))
    }

    @Test fun theNoteIsOneLinePerKindAndEmptyWithoutFlags() {
        assertEquals(listOf("⚠ N"), FlagNote.lines(flagged, "N", "D"))
        assertEquals(listOf("⚠ N", "↑ D"), FlagNote.lines(flagged + MarkdownLite.FLAG_DERIVED, "N", "D"))
        assertEquals(emptyList<String>(), FlagNote.lines("plain text", "N", "D"))
    }
}
