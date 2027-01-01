package org.ecangi.agent.iaaa.documents

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SheetRequestTest {
    private val table: (JSONObject) -> DocumentTable = { DocumentTable(listOf("a"), listOf(listOf(1))) }

    private fun named(vararg names: String) = JSONObject()
        .put("sheets", JSONArray(names.map { JSONObject().put("name", it) }))

    @Test fun sheetNamesAreOnesExcelOpens() {
        val names = SheetRequest.sheets(named("الدخل/المصروف", "x".repeat(40), "", "الدخل المصروف"), table).map {
            it.name }
        assertEquals(listOf("الدخل المصروف", "x".repeat(31), "Sheet3", "Sheet4"), names)
    }

    @Test fun oneTableIsOneSheetAndTooManyAreRefused() {
        assertEquals(1, SheetRequest.sheets(JSONObject(), table).size)
        assertThrows(IllegalArgumentException::class.java) {
            SheetRequest.sheets(JSONObject().put("sheets", JSONArray()), table) }
        assertThrows(IllegalArgumentException::class.java) {
            SheetRequest.sheets(named(*(1..21).map { "s$it" }.toTypedArray()), table)
        }
    }
}
