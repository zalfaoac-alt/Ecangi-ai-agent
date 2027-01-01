package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DocumentRequestTest {
    @Test fun validatesMixedStructuredBlocks() {
        val request = parseBlocks("docx")
        assertEquals("أرشيف <& \"", request.title)
        assertEquals(4, request.blocks.size)
        val table = (request.blocks.last() as DocumentBlock.Table).data
        assertEquals(listOf("اسم", "عدد"), table.allRows[0])
        assertEquals(listOf("ليمون", 4), table.allRows[1])
    }

    @Test fun refusesUnknownFormatsRaggedRowsAndInvalidXmlCharacters() {
        assertThrows(IllegalArgumentException::class.java) { parseBlocks("rtf") }
        assertThrows(IllegalArgumentException::class.java) { parseTable("csv", """{"rows":[["x","y"],["z"]]}""") }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentRequest.parse(JSONObject("""{"format":"pdf","title":"P","content":{"blocks":[{"type":"paragraph","text":"\u0001"}]}}"""))
        }
    }

    companion object {
        internal fun parseBlocks(format: String, title: String = "أرشيف <& \"") =
            DocumentRequest.parse(JSONObject().put("format", format).put("title", title).put("content",
                JSONObject("""{"blocks":[{"type":"heading","level":3,"text":"الملخّص"},
                    {"type":"paragraph","text":"<$& \"نص\" > \nSecond line"},
                    {"type":"bullets","items":["باب","نافذة"]},
                    {"type":"table","header":["اسم","عدد"],"rows":[["ليمون",4]]}]}""")))

        internal fun parseTable(format: String, content: String =
            """{"header":["Item","Quantity"],"rows":[["قلم <& \"أزرق\"",2],["=1+1",false],[" A,\nB ",null]]}""") =
            DocumentRequest.parse(JSONObject().put("format", format).put("title", "Stock").put("content",
            JSONObject(content)))
    }
}
