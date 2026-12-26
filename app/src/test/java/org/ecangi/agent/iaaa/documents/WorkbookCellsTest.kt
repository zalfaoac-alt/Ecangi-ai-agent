package org.ecangi.agent.iaaa.documents

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkbookCellsTest {
    private val sheet = "<worksheet><cols><col min=\"1\" max=\"1\"/></cols><sheetData><row r=\"1\" ht=\"30\">" +
        "<c r=\"A1\" t=\"s\" s=\"3\"><v>0</v></c><c r=\"C1\" s=\"4\"/></row>" +
        "<row r=\"3\"><c r=\"A3\" s=\"7\"><v>40</v></c><c r=\"B3\"><f>A3*2</f><v>80</v></c>" +
        "</row></sheetData></worksheet>"

    private fun parts() = mutableMapOf(
        "[Content_Types].xml" to "<Types><Override PartName=\"/xl/calcChain.xml\" ContentType=\"c\"/></Types>",
        "xl/workbook.xml" to "<workbook><sheets>" +
            "<sheet name=\"A &amp; B\" sheetId=\"1\" r:id=\"rId7\"/></sheets></workbook>",
        "xl/_rels/workbook.xml.rels" to "<Relationships><Relationship Id=\"rId7\" Target=\"worksheets/sheet1.xml\"/>" +
            "<Relationship Id=\"rId8\" Target=\"calcChain.xml\"/></Relationships>",
        "xl/calcChain.xml" to "<calcChain/>", "xl/worksheets/sheet1.xml" to sheet,
        "xl/sharedStrings.xml" to "<sst><si><t>Name</t></si></sst>")

    private fun set(parts: MutableMap<String, String>, cell: String, value: String) =
        WorkbookCells(parts).set(change("""{"op":"set_cell","cell":"$cell","value":$value}"""))

    private fun change(json: String) = DocumentChange.parse(JSONArray("[$json]")).single()

    @Test fun showsTheCellsWithTheirWords() {
        val book = WorkbookCells(parts())
        assertEquals(setOf("A & B"), book.sheets.keys)
        assertEquals(listOf("A1 = Name", "A3 = 40", "B3 = 80 (=A3*2)"), book.shown("A & B"))
    }

    @Test fun theCellKeepsItsLookAndOldTotalsDisappear() {
        val parts = parts()
        set(parts, "A3", "50")
        val written = parts.getValue("xl/worksheets/sheet1.xml")
        assertTrue("<c r=\"A3\" s=\"7\"><v>50</v></c><c r=\"B3\"><f>A3*2</f></c>" in written)
        assertTrue("<row r=\"1\" ht=\"30\">" in written)
        assertTrue("fullCalcOnLoad=\"1\"" in parts.getValue("xl/workbook.xml"))
        assertFalse("xl/calcChain.xml" in parts)
        assertFalse(parts.values.any { "calcChain" in it })
    }

    @Test fun aNewCellGoesToItsPlace() {
        val parts = parts()
        set(parts, "B1", "\"x\"")
        set(parts, "A2", "true")
        set(parts, "A9", "{\"formula\":\"=SUM(A1:A3)\"}")
        val order = Regex("<c r=\"([A-Z0-9]+)\"").findAll(parts.getValue("xl/worksheets/sheet1.xml"))
            .map { it.groupValues[1] }
        assertEquals(listOf("A1", "B1", "C1", "A2", "A3", "B3", "A9"), order.toList())
        assertThrows(IllegalArgumentException::class.java) {
            WorkbookCells(parts).set(change("""{"op":"set_cell","sheet":"No","cell":"A1","value":1}"""))
        }
    }
}
