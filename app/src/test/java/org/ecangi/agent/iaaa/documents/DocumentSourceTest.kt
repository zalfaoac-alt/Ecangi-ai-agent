package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocumentSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theSourceComesBackAsItWasAndABrokenOneIsNoSource() {
        val source = DocumentSource("docx", "عنوان", JSONObject("""{"blocks":[]}"""), 3, "عنوان-2.docx", true)
        DocumentSource.save(tmp.root, "عنوان-3.docx", source)
        val read = DocumentSource.read(tmp.root, "عنوان-3.docx")!!
        assertEquals(source.copy(content = read.content), read)
        assertEquals(source.content.toString(), read.content.toString())
        tmp.root.resolve(".source/x.docx.json").writeText("{")
        assertNull(DocumentSource.read(tmp.root, "x.docx"))
        assertNull(DocumentSource.read(tmp.root, "none.docx"))
    }

    /** Dot, 63accf68: neither place can be written: the file stays, and nobody claims a version or "final". */
    @Test fun whatCouldNotBeNotedIsSaidAndNotGuessed() {
        val files = DocumentFiles(tmp.root, { file, _, _ -> file.writeText("%PDF"); 1 }, { 1 })
        listOf(".source", ".source-spare").forEach { java.io.File(files.authored(), it).writeText("in the way") }
        val changes = DocumentChanges(files)
        val receipt = changes.create(DocumentRequest.parse(JSONObject("""{"format":"docx","title":"Offer","status":"draft",
            "content":{"blocks":[{"type":"paragraph","text":"x"}]}}""")), {})
        assertEquals(false, receipt.sourceKept)
        assertTrue(DocumentProof.receipt(receipt).has("version_and_draft"))
        val row = changes.open("").getJSONArray("documents").getJSONObject(0)
        assertEquals("unknown", row.getString("version_and_draft"))
        assertEquals(false, row.has("draft") || row.has("version"))
    }
}
