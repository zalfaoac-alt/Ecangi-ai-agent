package org.ecangi.agent.iaaa.tools.formats

import org.junit.Assert.assertEquals
import org.junit.Test

class SheetDatesTest {
    @Test fun theDaysOfExcelAreCountedAsExcelCountsThem() {
        val dates = SheetDates.of("<cellXfs><xf numFmtId=\"14\"/></cellXfs>", null)
        assertEquals("1900-01-01", dates.shown("1", 0))
        assertEquals("1900-03-01", dates.shown("61", 0))
        assertEquals("06:00", dates.shown("0.25", 0))
        assertEquals("text", dates.shown("text", 0))
        assertEquals("61", dates.shown("61", 1))
        val mac = SheetDates.of("<cellXfs><xf numFmtId=\"14\"/></cellXfs>", "<workbookPr date1904=\"1\"/>")
        assertEquals("1904-01-02", mac.shown("1", 0))
        assertEquals(listOf(0, 25, 26, 702), listOf("A", "Z", "AA", "AAA").map(SheetDates::column))
    }
}
