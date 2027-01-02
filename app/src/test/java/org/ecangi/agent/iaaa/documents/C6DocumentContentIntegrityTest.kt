package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseTable
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** C6-AUD-04: correctly structured files with incorrect content must not pass content checks. */
class C6DocumentContentIntegrityTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun csvWithWrongQuantityButSameRowCountIsRejected() {
        val request = parseTable("csv", """{"header":["Item","Quantity"],"rows":[["Synthetic",17]]}""")
        val expected = TextDocuments.content(request)
        val altered = expected.replace("Synthetic,17", "Synthetic,71")
        assertNotEquals(expected, altered)
        assertEquals(DocumentChecks.csvRows(expected), DocumentChecks.csvRows(altered))
        val file = tmp.newFile().apply { writeText(altered) }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentChecks.verify(request, file, null) { error("Not PDF") }
        }
    }

    @Test fun jsonWithMissingBlocksButCorrectTitleIsRejected() {
        val request = parseBlocks("json")
        val altered = JSONObject(TextDocuments.content(request))
        altered.getJSONObject("content").put("blocks", JSONArray())
        val file = tmp.newFile().apply { writeText(altered.toString()) }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentChecks.verify(request, file, null) { error("Not PDF") }
        }
    }

    @Test fun genuineCsvAndJsonIncludingArabicAndEscapingRemainAccepted() {
        for (request in listOf(parseTable("csv"), parseBlocks("json"))) {
            val file = tmp.newFile().apply { writeText(TextDocuments.content(request)) }
            assertTrue(DocumentChecks.verify(request, file, null) { error("Not PDF") }.isNotEmpty())
        }
    }
}
