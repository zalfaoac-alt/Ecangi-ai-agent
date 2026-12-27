package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetPartsTest {
    @Test fun eachSheetIsAPartOfItsOwnWithTypedCells() {
        val parts = SheetParts.of(listOf(DocumentTable(listOf("المادة", "السعر"),
            listOf(listOf("زيت & خل", 7.5), listOf("ملح", true)), "أسعار"),
            DocumentTable(emptyList(), listOf(List(28) { it }), "Wide")))
        assertEquals(setOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels",
            "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml"), parts.keys)
        val first = parts.getValue("xl/worksheets/sheet1.xml")
        assertTrue(first, first.contains("rightToLeft=\"1\"") && first.contains("زيت &amp; خل"))
        assertTrue(first, first.contains("<c r=\"B2\"><v>7.5</v></c>") &&
            first.contains("<c r=\"B3\" t=\"b\"><v>1</v></c>"))
        val wide = parts.getValue("xl/worksheets/sheet2.xml")
        assertTrue(wide, wide.contains("<c r=\"AB1\"><v>27</v></c>"))
        assertFalse(wide, wide.contains("rightToLeft"))
    }
}
