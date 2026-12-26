package org.ecangi.agent.iaaa.documents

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
}
