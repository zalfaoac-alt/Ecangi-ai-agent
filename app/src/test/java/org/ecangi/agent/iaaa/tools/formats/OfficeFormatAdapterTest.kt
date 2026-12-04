package org.ecangi.agent.iaaa.tools.formats

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficeFormatAdapterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(name: String, parts: Map<String, String>): File = File(tmp.root, name).also { f ->
        ZipOutputStream(f.outputStream()).use { z -> parts.forEach { (n, x) -> z.putNextEntry(ZipEntry(n)); z.write(x.toByteArray()); z.closeEntry() } }
    }

    @Test fun wordParagraphsAndArabicAreRead() = runBlocking {
        val xml = "<w:document><w:body><w:p><w:r><w:t>سامر حدّاد</w:t></w:r></w:p>" +
            "<w:p><w:r><w:t xml:space=\"preserve\">Import manager </w:t></w:r><w:r><w:t>&amp; team lead</w:t></w:r></w:p></w:body></w:document>"
        val text = OfficeFormatAdapter().extractText(zip("cv.docx", mapOf("word/document.xml" to xml)))
        assertEquals("سامر حدّاد\nImport manager & team lead", text)
    }

    @Test fun spreadsheetRowsUseSharedAndInlineStrings() = runBlocking {
        val shared = "<sst><si><t>Item</t></si><si><t>Rent</t></si></sst>"
        val sheet = "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"inlineStr\"><is><t>USD</t></is></c></row>" +
            "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>1</v></c><c r=\"B2\"><v>450</v></c></row></sheetData></worksheet>"
        val book = "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Budget\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Notes\" sheetId=\"2\" r:id=\"rId2\"/></sheets></workbook>"
        val rels = "<Relationships><Relationship Id=\"rId1\" Type=\"x\" Target=\"worksheets/sheet2.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"x\" Target=\"worksheets/sheet1.xml\"/></Relationships>"
        val notes = "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>ok</t></is></c><c r=\"B1\"/></row></sheetData></worksheet>"
        val text = OfficeFormatAdapter().extractText(zip("b.xlsx", mapOf("xl/sharedStrings.xml" to shared,
            "xl/worksheets/sheet2.xml" to sheet, "xl/worksheets/sheet1.xml" to notes, "xl/workbook.xml" to book,
            "xl/_rels/workbook.xml.rels" to rels)))
        assertEquals("Sheet: Budget\nRow 1: A1=\"Item\"; B1=\"USD\"\nRow 2: A2=\"Rent\"; B2=\"450\"\n\nSheet: Notes\nRow 1: A1=\"ok\"; B1=blank", text)
    }

    @Test fun sparseWorkbookKeepsCellReferencesEmptyRowsFormulasAndUnits() = runBlocking {
        val sheet = """<worksheet><sheetData>
            <row r="2"/><row r="5"><c t="inlineStr" r="B5"><is><t>Amount</t></is></c>
            <c r="D5"/><c s="1" r="E5"><f>B6+C6</f><v>27</v></c></row>
            <row r="6"><c r="B6"><v>15</v></c><c r="C6"><v>12</v></c><c r="AA6"><f t="shared" si="0"/></c></row>
            </sheetData></worksheet>"""
        val styles = """<styleSheet><numFmts><numFmt formatCode="0.00 &quot;USD&quot;" numFmtId="164"/></numFmts>
            <cellXfs><xf numFmtId="0"/><xf numFmtId="164"/></cellXfs></styleSheet>"""
        val book = """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet r:id="id9" name="Ledger"/></sheets></workbook>"""
        val rels = """<Relationships><Relationship Target="/xl/worksheets/sheet5.xml" Id="id9"/></Relationships>"""
        val text = OfficeFormatAdapter().extractText(zip("sparse.xlsx", mapOf("xl/worksheets/sheet5.xml" to sheet,
            "xl/styles.xml" to styles, "xl/workbook.xml" to book, "xl/_rels/workbook.xml.rels" to rels)))
        assertTrue(text, text.startsWith("Sheet: Ledger\n"))
        assertTrue(text, text.contains("Row 2: blank"))
        assertTrue(text, text.contains("Rows 3–4: blank"))
        assertTrue(text, text.contains("""A5:A5=blank; B5="Amount"; C5:C5=blank; D5=blank; E5=formula="B6+C6", cached="27""""))
        assertTrue(text, text.contains("USD"))
        assertTrue(text, text.contains("AA6=formula not stored here, cached=blank"))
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
        assertEquals(listOf("Row 1: A1=\"Item\""), OfficeFormatAdapter.sheetRows("<row><c t=\"inlineStr\"><is><t>Item</t></is></c></row><row><c><v>1", emptyList()))
    }

    @Test fun equivalentExcelNamespacesKeepCoordinatesValuesAndFormulas() = runBlocking {
        val uri = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        val xml = """<worksheet xmlns="$uri"><sheetData><row r="1"><c r="B1"><v>123</v></c>
            <c r="D1"><f>B1*2</f><v>246</v></c></row></sheetData></worksheet>"""
        val standard = OfficeFormatAdapter().extractWithScope(zip("plain.xlsx", mapOf("xl/worksheets/sheet1.xml" to xml)))
        val prefixed = xml.replace("xmlns=", "xmlns:x=").replace(Regex("(<\\/?)(\\w+)"), "$1x:$2")
        val alternate = OfficeFormatAdapter().extractWithScope(zip("prefix.xlsx", mapOf("xl/worksheets/sheet1.xml" to prefixed)))
        assertTrue(standard.text, standard.text.contains("B1=\"123\"; C1:C1=blank; D1=formula=\"B1*2\", cached=\"246\""))
        assertEquals(standard, alternate)
    }

    @Test fun missingWorkbookSheetAndInvalidSharedStringCannotBeReportedAsBlank() = runBlocking {
        val xml = """<worksheet><sheetData><row r="1"><c r="A1" t="s"><v>42</v></c></row></sheetData></worksheet>"""
        val invalid = zip("invalid.xlsx", mapOf("xl/worksheets/sheet1.xml" to xml))
        assertTrue(runCatching { OfficeFormatAdapter().extractWithScope(invalid) }.isFailure)
        val workbook = """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
            <sheets><sheet name="Inventory" r:id="r1"/><sheet name="Missing" r:id="r2"/></sheets></workbook>"""
        val relationships = """<Relationships><Relationship Id="r1" Target="worksheets/sheet1.xml"/>
            <Relationship Id="r2" Target="worksheets/sheet2.xml"/></Relationships>"""
        val missing = zip("missing.xlsx", mapOf("xl/workbook.xml" to workbook, "xl/_rels/workbook.xml.rels" to relationships,
            "xl/worksheets/sheet1.xml" to "<worksheet><sheetData/></worksheet>"))
        assertTrue(runCatching { OfficeFormatAdapter().extractWithScope(missing) }.isFailure)
    }
}
