package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextMoreTest {
    @Test fun emptyAndBlankInputHaveNoBlocks() {
        assertTrue(PdfText.blocks("").isEmpty())
        assertTrue(PdfText.blocks("  \n\t\n").isEmpty())
    }

    @Test fun rulerLinesOfDashesEqualsAndEmDashesAreDropped() {
        assertTrue(PdfText.blocks("---\n=====\n————\n-").isEmpty())
    }

    @Test fun everyBulletMarkerBecomesTheSameBullet() {
        val blocks = PdfText.blocks("- one\n* two\n• three")
        assertEquals(listOf("• one", "• two", "• three"), blocks.map { it.text })
        assertTrue(blocks.all { it.style == PdfText.Style.BULLET })
    }

    @Test fun headingsWithoutASpaceAfterTheHashAreHeadings() {
        assertEquals(PdfText.Block("Skills", PdfText.Style.HEADING), PdfText.blocks("###Skills").single())
        assertEquals(PdfText.Block("Summary", PdfText.Style.HEADING), PdfText.blocks("## Summary").single())
    }

    @Test fun boldMarkersOfBothKindsAreRemovedEverywhere() {
        val blocks = PdfText.blocks("# **Big** title\n__Bold__ and **more** text\n- __item__")
        assertEquals(PdfText.Block("Big title", PdfText.Style.TITLE), blocks[0])
        assertEquals(PdfText.Block("Bold and more text", PdfText.Style.BODY), blocks[1])
        assertEquals(PdfText.Block("• item", PdfText.Style.BULLET), blocks[2])
    }

    @Test fun arabicAndFrenchTextKeepTheirOrderAndLeadingSpacesAreTrimmed() {
        val blocks = PdfText.blocks("   # سيرة ذاتية  \r\n  - خبرة عشر سنوات\n  Résumé général")
        assertEquals(listOf("سيرة ذاتية", "• خبرة عشر سنوات", "Résumé général"), blocks.map { it.text })
        assertEquals(listOf(PdfText.Style.TITLE, PdfText.Style.BULLET, PdfText.Style.BODY), blocks.map { it.style })
    }

    @Test fun aDashInsideTextIsNotARuler() {
        assertEquals(PdfText.Block("-x-", PdfText.Style.BODY), PdfText.blocks("-x-").single())
        assertEquals(PdfText.Block("2020 - 2024", PdfText.Style.BODY), PdfText.blocks("2020 - 2024").single())
    }
}
