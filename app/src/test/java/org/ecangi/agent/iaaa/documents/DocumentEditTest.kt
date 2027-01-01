package org.ecangi.agent.iaaa.documents

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentEditTest {
    private val letter = DocumentSource("docx", "عرض 2025", JSONObject("""{"blocks":[
        {"type":"heading","text":"السعر","level":2},{"type":"paragraph","text":"السعر 100 دولار"},
        {"type":"bullets","items":["توصيل","ضمان"]}]}"""))

    private fun edits(json: String) = DocumentChange.parse(JSONArray(json))
    private fun texts(edited: DocumentEdit.Edited) = edited.content.getJSONArray("blocks").let { blocks ->
        (0 until blocks.length()).map { blocks.getJSONObject(it).toString() }
    }

    @Test fun onlyTheAskedPartsChangeAndNumbersStayThoseHeSaw() {
        val edited = DocumentEdit.apply(letter, edits("""[{"op":"delete_part","part":1},
            {"op":"insert_after","part":3,"block":{"type":"paragraph","text":"شكرا"}},
            {"op":"replace_text","find":"100","with":"120"}]"""))
        assertEquals(3, texts(edited).size)
        assertTrue("السعر 120 دولار" in texts(edited)[0])
        assertTrue("ضمان" in texts(edited)[1])
        assertTrue("شكرا" in texts(edited)[2])
        assertEquals(1, edited.untouched)
        assertTrue("100" in letter.content.toString())   // the version before is not touched
    }

    @Test fun aMissingOrRepeatedTextIsNeverGuessed() {
        assertThrows(IllegalArgumentException::class.java) {
            DocumentEdit.apply(letter, edits("""[{"op":"replace_text","find":"200","with":"1"}]"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentEdit.apply(letter, edits("""[{"op":"replace_text","find":"السعر","with":"الثمن"}]"""))
        }
        val all = DocumentEdit.apply(letter,
            edits("""[{"op":"replace_text","find":"السعر","with":"الثمن","all":true}]"""))
        assertEquals(2, texts(all).count { "الثمن" in it })
        assertThrows(IllegalArgumentException::class.java) {
            DocumentEdit.apply(letter, edits("""[{"op":"delete_part","part":9}]"""))
        }
        assertThrows(IllegalArgumentException::class.java) { edits("""[{"op":"explode"}]""") }
    }

    @Test fun oneCellAndOneRowOfASheet() {
        val table = DocumentSource("xlsx", "Budget", JSONObject("""{"sheets":[{"name":"Jan","header":["Item","Cost"],
            "rows":[["Rent",500],["Food",200]]},{"name":"Feb","rows":[["Rent",510]]}]}"""))
        val edited = DocumentEdit.apply(table, edits("""[{"op":"set_cell","sheet":"Jan","cell":"B3","value":250},
            {"op":"add_row","sheet":"Jan","row":["Total",{"formula":"=SUM(B2:B3)"}]}]"""))
        val rows = edited.content.getJSONArray("sheets").getJSONObject(0).getJSONArray("rows")
        assertEquals(250, rows.getJSONArray(1).getInt(1))
        assertEquals(3, rows.length())
        assertEquals(1, edited.untouched)
        fun refused(bad: String) =
            assertThrows(IllegalArgumentException::class.java) { DocumentEdit.apply(table, edits(bad)) }
        refused("""[{"op":"set_cell","cell":"B3","value":1}]""")
        refused("""[{"op":"set_cell","sheet":"Jan","cell":"Z9","value":1}]""")
    }

    @Test fun cellAddresses() {
        assertEquals(CellAddress(28, 12), CellAddress.of("AB12"))
        assertThrows(IllegalArgumentException::class.java) { CellAddress.of("12") }
    }
}
