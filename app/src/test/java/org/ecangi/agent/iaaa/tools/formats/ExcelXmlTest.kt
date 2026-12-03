package org.ecangi.agent.iaaa.tools.formats

import org.junit.Assert.*
import org.junit.Test

class ExcelXmlTest {
    @Test fun aRelationshipAttributeKeepsItsUriNotItsOriginalPrefix() {
        val xml = """<s:workbook xmlns:s="http://purl.oclc.org/ooxml/spreadsheetml/main"
            xmlns:q="http://purl.oclc.org/ooxml/officeDocument/relationships">
            <s:sheets><s:sheet q:id="r1" name="R &amp; D"/></s:sheets></s:workbook>"""
        val parsed = ExcelXml.canonical(xml, "workbook")
        assertEquals(listOf("R & D" to "r1"), OfficeFormatAdapter.sheets(parsed))
    }

    @Test fun wrongRootsMissingSheetDataAndDtdAreRejected() {
        assertTrue(runCatching { ExcelXml.canonical("""<worksheet xmlns="urn:wrong"><sheetData/></worksheet>""", "worksheet") }.isFailure)
        assertTrue(runCatching { ExcelXml.canonical("""<worksheet/>""", "worksheet") }.isFailure)
        val declaration = """<!DOCTYPE worksheet [<!ENTITY x "replacement">]><worksheet><sheetData>&x;</sheetData></worksheet>"""
        assertTrue(runCatching { ExcelXml.canonical(declaration, "worksheet") }.isFailure)
    }
}
