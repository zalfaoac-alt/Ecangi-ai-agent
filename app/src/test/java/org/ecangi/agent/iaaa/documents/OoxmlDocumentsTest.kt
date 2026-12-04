package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseTable
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipFile

class OoxmlDocumentsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun wordIncludesEscapedMixedTextValidPartsRightToLeftAndTables() {
        val request = parseBlocks("docx")
        val file = tmp.newFile("report.docx")
        OoxmlDocuments.write(request, file)
        assertTrue(DocumentChecks.verify(request, file, null) { 0 }.contentVerified)
        ZipFile(file).use { zip ->
            assertEquals(OoxmlDocuments.wordParts.keys, zip.entries().asSequence().map { it.name }.toSet())
            val doc = zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().readText()
            assertTrue(doc.contains("أرشيف &lt;&amp; &quot;"))
            assertTrue(doc.contains("<w:bidi/>"))
            assertTrue(doc.contains("<w:rtl/>"))
            assertTrue(doc.contains("<w:tbl>"))
            assertTrue(doc.contains("<w:br/>"))
        }
    }

    @Test fun excelIncludesEscapingTypedCellsAndLiteralFormulaStrings() {
        val request = parseTable("xlsx")
        val file = tmp.newFile("stock.xlsx")
        OoxmlDocuments.write(request, file)
        assertTrue(DocumentChecks.verify(request, file, null) { 0 }.contentVerified)
        ZipFile(file).use { zip ->
            assertEquals(OoxmlDocuments.sheetParts.keys, zip.entries().asSequence().map { it.name }.toSet())
            val xml = zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).bufferedReader().readText()
            assertTrue(xml.contains("قلم &lt;&amp; &quot;أزرق&quot;"))
            assertTrue(xml.contains("<c r=\"B2\"><v>2</v></c>"))
            assertTrue(xml.contains("<c r=\"A3\" t=\"inlineStr\"><is><t xml:space=\"preserve\">=1+1</t>"))
            assertTrue(xml.contains("rightToLeft=\"1\""))
            assertFalse(xml.contains("<f>"))
        }
    }
}
