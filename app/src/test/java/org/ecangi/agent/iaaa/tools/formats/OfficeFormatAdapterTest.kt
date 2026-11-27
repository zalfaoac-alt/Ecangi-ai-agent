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
        val book = "<workbook><sheets><sheet name=\"Budget\" sheetId=\"1\"/></sheets></workbook>"
        val text = OfficeFormatAdapter().extractText(zip("b.xlsx", mapOf("xl/sharedStrings.xml" to shared,
            "xl/worksheets/sheet1.xml" to sheet, "xl/workbook.xml" to book)))
        assertEquals("Sheet: Budget\nItem | USD\nRent | 450", text)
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
}
