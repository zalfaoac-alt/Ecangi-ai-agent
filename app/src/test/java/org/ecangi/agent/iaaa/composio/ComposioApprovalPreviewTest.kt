package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioApprovalPreviewTest {
    @Test fun writePreviewKeepsTheOriginalWarningAndEscapesInvisibleControls() {
        val review = ComposioClient.Reviewed("fixture", "GMAIL_SEND_EMAIL", "gmail", "Send email",
            ComposioGate.Tier.STRICT, emptyList(), "v1", false)
        val preview = ComposioApprovalPreview.text(review,
            JSONObject().put("body", "Hello\nWorld\u202e"), "en")
        assertTrue(preview.contains("This requires your approval because it changes your account."))
        assertTrue(preview.contains("Hello\nWorld\\u202e"))
        assertFalse(preview.contains('\u202e'))
    }

    @Test fun readPreviewStillRequiresAccountSelectionInArabic() {
        val review = ComposioClient.Reviewed("fixture", "GMAIL_FETCH_EMAILS", "gmail", "Read mail",
            ComposioGate.Tier.READ_ONLY, emptyList(), "v1", false)
        val preview = ComposioApprovalPreview.text(review, JSONObject(), "ar")
        assertTrue(preview.contains("يتطلب موافقتك لاختيار الحساب"))
    }
}
