package org.ecangi.agent.iaaa.apps

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ApprovalPreviewTest {
    @Test fun preservesFullDescription() {
        val preview = object : ApprovalPreview {
            override fun preview(arguments: JSONObject) =
                PendingPreview("Calendar", arguments.getString("description"))
        }
        val description = "Meeting: 17:00 -> 18:00"
        assertEquals(PendingPreview("Calendar", description),
            preview.preview(JSONObject().put("description", description)))
    }
}
