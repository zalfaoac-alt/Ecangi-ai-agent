package org.ecangi.agent.iaaa.tools.formats

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficeFormatAdapterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(name: String, parts: Map<String, String>): File = File(tmp.root, name).also { f ->
        ZipOutputStream(f.outputStream()).use { z -> parts.forEach { (n, x) -> z.putNextEntry(ZipEntry(n));
            z.write(x.toByteArray()); z.closeEntry() } }
    }

    @Test fun wordParagraphsAndArabicAreRead() = runBlocking {
        val xml = "<w:document><w:body><w:p><w:r><w:t>سامر حدّاد</w:t></w:r></w:p>" +
            "<w:p><w:r><w:t xml:space=\"preserve\">Import manager </w:t></w:r><w:r><w:t>&amp; team lead</w:t></w:r></w:p></w:body></w:document>"
        val text = OfficeFormatAdapter().extractText(zip("cv.docx", mapOf("word/document.xml" to xml)))
        assertEquals("سامر حدّاد\nImport manager & team lead", text)
    }

    @Test fun spreadsheetRowsUseSharedAndInlineStrings() = runBlocking {
        val shared = "<sst><si><t>Item</t></si><si><t>Rent</t></si></sst>"
        val sheet = "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" " +
            "t=\"inlineStr\"><is><t>USD</t></is></c></row>" +
            "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>1</v></c><c r=\"B2\"><v>450</v></c></row></sheetData></worksheet>"
        val book = "<workbook><sheets><sheet name=\"Budget\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Notes\" " +
            "sheetId=\"2\" r:id=\"rId2\"/></sheets></workbook>"
        val rels = "<Relationships><Relationship Id=\"rId1\" Type=\"x\" Target=\"worksheets/sheet2.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"x\" Target=\"worksheets/sheet1.xml\"/></Relationships>"
        val notes = "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>ok</t></is></c><c " +
            "r=\"B1\"/></row></sheetData></worksheet>"
        val text = OfficeFormatAdapter().extractText(zip("b.xlsx", mapOf("xl/sharedStrings.xml" to shared,
            "xl/worksheets/sheet2.xml" to sheet, "xl/worksheets/sheet1.xml" to notes, "xl/workbook.xml" to book,
            "xl/_rels/workbook.xml.rels" to rels)))
        assertEquals("Sheet: Budget\nItem | USD\nRent | 450\n\nSheet: Notes\nok", text)
    }

    @Test fun datesTruthsAndEmptyPlacesStayWhatHeSees() = runBlocking {
        val styles = "<styleSheet><numFmts><numFmt numFmtId=\"164\" formatCode=\"dd/mm/yyyy;@\"/>" +
            "<numFmt numFmtId=\"165\" formatCode=\"#,##0&quot; days&quot;\"/></numFmts><cellStyleXfs><xf numFmtId=\"14\"/>" +
            "</cellStyleXfs><cellXfs><xf numFmtId=\"0\"/><xf numFmtId=\"164\"/><xf numFmtId=\"22\"/><xf numFmtId=\"165\"/></cellXfs></styleSheet>"
        val sheet = "<x:worksheet><x:row r=\"1\"><x:c r=\"A1\" s=\"1\"><x:v>46382</x:v></x:c><x:c r=\"D1\" " +
            "s=\"2\"><x:v>46382.5</x:v></x:c>" +
            "<x:c r=\"E1\" s=\"3\"><x:v>46382</x:v></x:c><x:c r=\"F1\" t=\"b\"><x:v>1</x:v></x:c><x:c r=\"G1\"><x:v>0.5</x:v></x:c></x:row></x:worksheet>"
        val book = "<x:workbook><x:sheets><x:sheet name=\"S\" sheetId=\"1\" r:id=\"rId1\"/></x:sheets></x:workbook>"
        val rels = "<Relationships><Relationship Type=\"x\" Target=\"/xl/worksheets/sheet1.xml\" " +
            "Id=\"rId1\"/></Relationships>"
        val text = OfficeFormatAdapter().extractText(zip("d.xlsx", mapOf("xl/styles.xml" to styles,
            "xl/worksheets/sheet1.xml" to sheet, "xl/workbook.xml" to book, "xl/_rels/workbook.xml.rels" to rels)))
        assertEquals("Sheet: S\n2026-12-26 |  |  | 2026-12-26 12:00 | 46382 | TRUE | 0.5", text)
    }

    @Test fun wordOnlineFilesAndFootnotesAreRead() = runBlocking {
        fun part(words: String) = "<w:p><w:r><w:t>$words</w:t></w:r></w:p>"
        assertEquals("Body\n\nFootnotes:\nNote", OfficeFormatAdapter().extractText(zip("o.docx",
            mapOf("word/document2.xml" to part("Body"), "word/footnotes.xml" to part("Note")))))
    }

    @Test fun slidesComeInOrder() = runBlocking {
        val text = OfficeFormatAdapter().extractText(zip("d.pptx", mapOf(
            "ppt/slides/slide10.xml" to "<p:sld><a:p><a:r><a:t>Ten</a:t></a:r></a:p></p:sld>",
            "ppt/slides/slide2.xml" to "<p:sld><a:p><a:r><a:t>Two</a:t></a:r></a:p></p:sld>")))
        assertEquals("Slide 1:\nTwo\n\nSlide 2:\nTen", text)
    }

    @Test fun otherFilesAreNotClaimed() {
        assertFalse(OfficeFormatAdapter().supports(File("a.pdf")))
        assertTrue(OfficeFormatAdapter().supports(File("A.DOCX")))
    }

    @Test fun aPartLargerThanItClaimsIsRefused() {
        val big = java.io.ByteArrayInputStream(ByteArray(2048))
        assertThrows(IllegalArgumentException::class.java) { OfficeFormatAdapter.readCapped(big, 1024) }
    }

    @Test fun brokenXmlEndsQuietly() {
        assertEquals(listOf("Item"), OfficeFormatAdapter.sheetRows(
            "<row><c t=\"inlineStr\"><is><t>Item</t></is></c></row><row><c><v>1", emptyList()))
    }

    /** Word and Excel write signs as numbers too; an escaped sign is read once, never twice. */
    @Test fun signsWrittenAsNumbersAreRead() {
        assertEquals("L’été «é» 😀", OfficeFormatAdapter.unescape("L&#8217;&#xE9;t&#233; «&#233;» &#x1F600;"))
        assertEquals("&lt;b> &nope; &#0;", OfficeFormatAdapter.unescape("&amp;lt;b&gt; &nope; &#0;"))
    }
}
