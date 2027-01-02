package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseTable
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextDocumentsTest {
    @Test fun csvQuotesCommasQuotesAndMultilineArabicAndKeepsFormulasLiteral() {
        val text = TextDocuments.content(parseTable("csv"))
        assertTrue(text.startsWith("Item,Quantity\r\n"))
        assertTrue(text.contains("\"قلم <& \"\"أزرق\"\"\",2"))
        assertTrue(text.contains("'=1+1,false"))
        assertTrue(text.contains("\" A,\nB \","))
        assertEquals(4, DocumentChecks.csvRows(text))
    }

    @Test fun rendersStructuredJsonMarkdownAndEscapedHtml() {
        val json = JSONObject(TextDocuments.content(parseBlocks("json")))
        assertEquals(4, json.getJSONObject("content").getJSONArray("blocks").length())
        val md = TextDocuments.content(parseBlocks("md"))
        assertTrue(md.contains("### الملخّص"))
        assertTrue(md.contains("- باب"))
        assertTrue(md.contains("| ليمون | 4 |"))
        val html = TextDocuments.content(parseBlocks("html", "<script>"))
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(html.contains("<td dir=\"auto\">ليمون</td>"))
        assertTrue(html.contains("&quot;نص&quot;"))
    }

    @Test fun aTableWithoutTitlesGetsNoEmptyTitleRow() {
        val request = parseBlocks("html")
        fun page(header: List<Any>) = TextDocuments.content(request.copy(blocks = listOf(
            DocumentBlock.Table(DocumentTable(header, listOf(listOf("a", 1)))))))
        assertFalse(page(emptyList()).contains("<thead>"))
        assertTrue(page(listOf("Item", "Count")).contains("<thead>"))
    }
}
