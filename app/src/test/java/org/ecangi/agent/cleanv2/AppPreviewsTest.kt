package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.documents.DocumentsModule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppPreviewsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aDocumentIsShownItselfAndAnUnknownToolKeepsItsOwnText() {
        val phone = FakePhone(folder.root)
        val shown = AppPreviews.of(DocumentsModule.TOOL, phone)!!.preview(JSONObject().put("title", "تقرير")
            .put("format", "docx").put("content", JSONObject().put("paragraphs", org.json.JSONArray().put("نص"))))
        assertEquals("تقرير (docx)", shown.target)
        assertNull(AppPreviews.of("get_time", phone))
    }
}
