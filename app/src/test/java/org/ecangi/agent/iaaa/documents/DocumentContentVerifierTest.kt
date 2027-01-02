package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Independent fixtures: neither expected values nor their files come from TextDocuments. */
class DocumentContentVerifierTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun request(format: String, content: String) = DocumentRequest.parse(
        JSONObject().put("format", format).put("title", "Independent inventory").put("content", JSONObject(content)))
    private fun csv() = request("csv", """{"header":["Item","Quantity"],"rows":[["مخزون",17],["Carton",29]]}""")
    private fun json() = request("json", """{"blocks":[{"type":"heading","text":"Stock","level":3},{"type":"table","header":["Qty","Active"],"rows":[[17,true],[29,false]]}],"revision":4}""")
    private fun file(text: String) = tmp.newFile().apply { writeText(text) }
    private fun verify(r: DocumentRequest, f: File) = DocumentChecks.verify(r, f, null) { error("Not PDF") }
    // Independent fixture reader, deliberately scoped to the simple comma-free rows below.
    private fun cells(f: File) = f.readLines().map { row -> row.split(',').map { it.removeSurrounding("\"") } }
    private fun accepted(r: DocumentRequest, f: File) { assertTrue(verify(r, f).isNotEmpty()) }
    private fun rejected(r: DocumentRequest, f: File) {
        assertThrows(IllegalArgumentException::class.java) { verify(r, f) }
    }

    @Test fun csvEquivalentQuotingPreservesRequestedRowsAndValues() {
        val r = csv()
        val f = file("\"Item\",\"Quantity\"\r\n\"مخزون\",\"17\"\r\n\"Carton\",\"29\"\r\n")
        assertEquals(r.table!!.allRows.map { row -> row.map(Any::toString) }, cells(f))
        accepted(r, f)
    }

    @Test fun csvWrongQuantityWithCorrectShapeIsRejected() {
        val r = csv()
        val f = file("Item,Quantity\r\nمخزون,71\r\nCarton,29\r\n")
        val rows = cells(f)
        assertEquals(r.table!!.allRows.size, rows.size)
        assertEquals(listOf("مخزون", "71"), rows[1])
        assertEquals(17, r.table.rows[0][1])
        rejected(r, f)
    }

    @Test fun csvFormulaLiteralProtectionRemainsMandatory() {
        val r = request("csv", """{"rows":[["=2+2",17],["normal",29]]}""")
        val literal = file("'=2+2,17\r\nnormal,29\r\n")
        accepted(r, literal)
        rejected(r, file("=2+2,17\r\nnormal,29\r\n"))
    }

    @Test fun jsonEquivalentSerializationRetainsTypesAndArrayOrder() {
        val r = json()
        val f = file("""{"content":{"revision":4,"blocks":[{"level":3,"text":"Stock","type":"heading"},{"rows":[[17,true],[29,false]],"header":["Qty","Active"],"type":"table"}]},"title":"Independent inventory"}""")
        val actual = JSONObject(f.readText())
        assertEquals(r.title, actual.getString("title"))
        val content = actual.getJSONObject("content")
        assertEquals(4, content.getInt("revision"))
        val blocks = content.getJSONArray("blocks")
        assertEquals("Stock", blocks.getJSONObject(0).getString("text"))
        val rows = blocks.getJSONObject(1).getJSONArray("rows")
        assertEquals(17, rows.getJSONArray(0).get(0))
        assertEquals(true, rows.getJSONArray(0).get(1))
        assertEquals(29, rows.getJSONArray(1).get(0))
        assertEquals(false, rows.getJSONArray(1).get(1))
        accepted(r, f)
    }

    @Test fun jsonMissingContentWithCorrectTitleIsRejected() {
        val r = json()
        val f = file("""{"title":"Independent inventory","content":{"revision":4,"blocks":[{"type":"heading","text":"Stock","level":3}]}}""")
        val parsed = JSONObject(f.readText())
        assertEquals(r.title, parsed.getString("title"))
        assertEquals(1, parsed.getJSONObject("content").getJSONArray("blocks").length())
        rejected(r, f)
    }

    @Test fun jsonWrongTypeOrArrayOrderIsRejected() {
        val r = json()
        val f = file("""{"title":"Independent inventory","content":{"revision":4,"blocks":[{"type":"heading","text":"Stock","level":3},{"type":"table","header":["Qty","Active"],"rows":[["17",true],[29,false]]}]}}""")
        assertTrue(JSONObject(f.readText()).getJSONObject("content").getJSONArray("blocks").getJSONObject(
            1).getJSONArray("rows").getJSONArray(0).get(0) is String)
        rejected(r, f)
        rejected(r, file(f.readText().replace("[[\"17\",true],[29,false]]", "[[29,false],[17,true]]")))
    }
}
