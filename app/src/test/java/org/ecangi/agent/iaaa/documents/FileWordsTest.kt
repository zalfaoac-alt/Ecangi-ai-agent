package org.ecangi.agent.iaaa.documents

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileWordsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aWorkbookMadeElsewhereIsReadAndOneCellChanged() {
        val book = tmp.newFile("book.xlsx")
        OoxmlDocuments.write(DocumentRequest.parse(org.json.JSONObject("""{"format":"xlsx","title":"B","content":{
            "header":["Item","Cost"],"rows":[["Rent",500],["Double",{"formula":"=B2*2"}]]}}""")), book)
        assertEquals("[Sheet1]", FileWords.shown(book, DocumentFormat.XLSX).getString(0))
        val copy = tmp.newFile("copy.xlsx")
        val checks = FileWords.write(book, DocumentFormat.XLSX, DocumentChange.parse(JSONArray(
            """[{"op":"set_cell","cell":"B2","value":600},
                {"op":"replace_text","find":"Rent","with":"Loyer"}]""")), copy)
        assertTrue("2 parts changed" in checks.last())
        val words = FileWords.shown(copy, DocumentFormat.XLSX).toString()
        assertTrue("B2 = 600" in words && "Loyer" in words && "1000" !in words)
    }

    @Test fun partsOfTheDocumentCannotBeMovedInAnAttachedFile() {
        val text = tmp.newFile("a.md").apply { writeText("hello") }
        assertThrows(IllegalArgumentException::class.java) {
            FileWords.write(text, DocumentFormat.MD,
                DocumentChange.parse(JSONArray("""[{"op":"delete_part","part":1}]""")),
                tmp.newFile("b.md"))
        }
    }
}
