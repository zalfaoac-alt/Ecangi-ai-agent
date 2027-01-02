package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPiecesTest {
    @Test fun laysOutAllBlocksInOrderBeforeRendering() {
        val request = parseBlocks("pdf")
        val pieces = PdfPiece.of(request)
        assertEquals(PdfPiece.Text(request.title, 22f, true), pieces.first())
        assertTrue(pieces.any { it is PdfPiece.Text && it.text.startsWith("• باب") })
        assertEquals(listOf<Any>("ليمون", 4), (pieces.last() as PdfPiece.Table).data.rows.single())
    }

    @Test fun aChartKeepsItsTitleAndTheSourceOfItsNumbers() {
        val request = DocumentRequest.parse(JSONObject("""{"format":"pdf","title":"T","content":{"blocks":[
            {"type":"chart","kind":"pie","title":"Costs","labels":["a","b"],"values":[1,3],"unit":"USD","source":"Invoices"}]}}"""))
        val pieces = PdfPiece.of(request)
        assertEquals("Costs", (pieces[1] as PdfPiece.Text).text)
        assertTrue((pieces[2] as PdfPiece.Chart).spec.pie)
        assertEquals("USD · Invoices", (pieces[3] as PdfPiece.Text).text)
    }

    @Test fun columnsFillThePageAndALongOneGetsMore() {
        val widths = PdfPiece.columns(DocumentTable(listOf("#", "وصف طويل لما في الصف من كلام"),
            listOf(listOf(1, "x"))), 499)
        assertEquals(499, widths.sum())
        assertTrue(widths[1] > 3 * widths[0])
    }
}
