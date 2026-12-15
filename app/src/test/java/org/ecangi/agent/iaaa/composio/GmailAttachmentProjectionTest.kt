package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GmailAttachmentProjectionTest {
    @Test fun emptyOrInlinePartsDoNotBecomeAttachments() {
        assertEquals(0, GmailAttachmentProjection.metadata(JSONObject()).length())
        assertEquals(0,
            GmailAttachmentProjection.metadata(JSONObject("""{"payload":{"filename":"","body":{"size":10,"data":"fixture"}}}""")).length())
    }

    @Test fun nestedPartsContainOnlySafeMetadataAndNonnegativeSizes() {
        val result = GmailAttachmentProjection.metadata(JSONObject("""{"payload":{"parts":[{"filename":"note.txt","body":{"size":42,"attachmentId":"fixture_id","data":"fixture_bytes"}},{"filename":"bad.txt","body":{"size":-1}},{"filename":"unknown.txt","body":{}}]}}"""))
        assertEquals(1, result.length())
        assertEquals(setOf("filename", "size"), result.getJSONObject(0).keys().asSequence().toSet())
        assertEquals("note.txt", result.getJSONObject(0).getString("filename"))
        assertEquals(42L, result.getJSONObject(0).getLong("size"))
        assertFalse(result.toString().contains("fixture_"))
    }
}
