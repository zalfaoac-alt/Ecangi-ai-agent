package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlidePartsTest {
    @Test fun arabicLinesRunFromTheRightAndMarksAreEscaped() {
        val parts = SlideParts.of(listOf(Slide("عرض"),
            Slide("A & B", listOf(Slide.Line("نقطة <أولى>", true), Slide.Line("plain", false)))))
        val slide = parts.getValue("ppt/slides/slide2.xml")
        assertTrue(slide.contains("algn='r' rtl='1'") && slide.contains("نقطة &lt;أولى&gt;"))
        assertTrue(slide.contains("A &amp; B"))
        assertEquals(1, Regex("buChar").findAll(slide).count())
        assertEquals(9 + 2 * 2, parts.size)
        assertTrue(parts.getValue("ppt/presentation.xml").contains("r:id='rId3'"))
    }

    @Test fun theToolOffersPresentations() =
        assertEquals(DocumentFormat.PPTX, DocumentRequest.parse(JSONObject("""{"format":"pptx","title":"t",
            "content":{"blocks":[{"type":"paragraph","text":"x"}]}}""")).format)
}
