package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/** Owner's phone, 26 Dec 2026: the change column was written as the words "=(C2-B2)/B2" and computed nothing. */
class SheetFormulaTest {
    @get:Rule val tmp = TemporaryFolder()

    private val production = """{"header":["المنتج","إنتاج 2024","إنتاج 2025","التغيّر"],"rows":[
        ["زيت الزيتون",3200,2560,{"formula":"=(C2-B2)/B2","percent":true}],
        ["العسل",410,615,{"formula":"=(C3-B3)/B3","percent":true}],
        ["الصعتر",780,790,{"formula":"(C4-B4)/B4","percent":true}]]}"""

    private fun part(file: File, name: String) = ZipFile(file).use { zip ->
        zip.getInputStream(zip.getEntry(name)).bufferedReader().readText()
    }

    @Test fun theChangeColumnIsRealFormulasWithTheRightResults() {
        val request = parseTable("xlsx", production)
        val shown = request.sheets.single().rows.map { (it.last() as SheetFormula).shown }
        assertEquals(listOf("-20%", "50%", "1.3%"), shown)
        val file = tmp.newFile("change.xlsx")
        OoxmlDocuments.write(request, file)
        assertEquals(2, DocumentChecks.verify(request, file, null) { 0 }.size)
        val sheet = part(file, "xl/worksheets/sheet1.xml")
        assertTrue(sheet, sheet.contains("<c r=\"D2\" s=\"1\"><f>(C2-B2)/B2</f><v>-0.2</v></c>"))
        assertFalse(sheet.contains(">=(C2"))
        assertTrue(part(file, "xl/styles.xml").contains("0.0%"))
    }

    @Test fun aWrongResultInTheFileIsNoticed() {
        val request = parseTable("xlsx", production)
        val file = tmp.newFile("wrong.xlsx")
        OoxmlDocuments.write(request, file)
        val changed = request.sheets.single().let { sheet ->
            sheet.copy(rows = sheet.rows.map { row ->
                row.dropLast(1) + (row.last() as SheetFormula).copy(value = 7.toBigDecimal())
            })
        }
        assertThrows(IllegalArgumentException::class.java) {
            OfficeContentVerifier.verify(request.copy(sheets = listOf(changed)), file)
        }
    }

    @Test fun wordsThatLookLikeAFormulaStayWords() {
        val request = parseTable("xlsx")
        assertEquals("=1+1", request.sheets.single().rows[1][0])
    }

    @Test fun formulasBelongToExcelOnlyAndMustBeComputable() {
        assertThrows(IllegalArgumentException::class.java) { parseTable("csv", production) }
        listOf("=B9/2", "=A2+1", "=D2", "=1/0", "=HYPERLINK(1,2)", "=WEBSERVICE(B2)", "=cmd|x", "=SUM(", "")
            .forEach { bad ->
            assertThrows(bad, IllegalArgumentException::class.java) {
                parseTable("xlsx", """{"header":["a","b","c","d"],"rows":[["x",1,2,{"formula":"$bad"}]]}""")
            }
        }
    }

    @Test fun severalSheetsKeepTheirNames() {
        val request = parseTable("xlsx", """{"sheets":[{"name":"الإنتاج","header":["a"],"rows":[[1]]},
            {"name":"a/b","rows":[[2]]},{"name":"الإنتاج","rows":[[3]]}]}""")
        assertEquals(listOf("الإنتاج", "a b", "Sheet3"), request.sheets.map { it.name })
        val file = tmp.newFile("sheets.xlsx")
        OoxmlDocuments.write(request, file)
        assertEquals(2, DocumentChecks.verify(request, file, null) { 0 }.size)
        assertTrue(part(file, "xl/workbook.xml").contains("sheetId=\"3\""))
    }
}
