package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class IndependentRouteDocumentTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun invalidExplicitStatusCannotCreateARevisionOrChangeOriginal() {
        val files = DocumentFiles(tmp.root, { file, _, _ -> file.writeText("%PDF"); 1 }, { 1 })
        val changes = DocumentChanges(files)
        changes.create(DocumentRequest.parse(JSONObject("""{"format":"docx","title":"Offer","status":"final","content":{"blocks":[{"type":"paragraph","text":"Price 100"}]}}""")), {})
        val original = files.find("Offer.docx")!!
        val bytes = original.readBytes()
        fun input(status: Any? = null) = JSONObject().put("file","Offer.docx").put("edits",JSONArray()
            .put(JSONObject().put("op","replace_text").put("find","100").put("with","90")))
            .apply { if(status != null) put("status",status) }
        for (invalid in listOf("garbage", 1, true, JSONObject.NULL)) {
            assertThrows(IllegalArgumentException::class.java) { changes.edit(input(invalid), {}) }
            assertArrayEquals(bytes, original.readBytes())
            assertEquals(1,changes.open("").getJSONArray("documents").length())
        }
        val draft=changes.edit(input("draft"),{})
        assertTrue(draft.getBoolean("draft"))
        val final=changes.edit(input("final"),{})
        assertFalse(final.getBoolean("draft"))
        val omitted=changes.edit(input(),{})
        assertFalse(omitted.getBoolean("draft"))
        assertArrayEquals(bytes,original.readBytes())
        assertEquals(4,changes.open("").getJSONArray("documents").length())
    }
}
