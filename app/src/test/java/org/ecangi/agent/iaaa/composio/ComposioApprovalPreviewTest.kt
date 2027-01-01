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

    @Test fun aSendIsSaidPlainlyInArabicWithNamedFieldsAndNoConnectorEnglish() {
        val review = ComposioClient.Reviewed("fixture", "GMAIL_SEND_EMAIL", "gmail",
            "This action sends an email using the Gmail API", ComposioGate.Tier.STRICT, emptyList(), "v1", false)
        val preview = ComposioApprovalPreview.text(review, JSONObject().put("recipient_email", "a@b.com")
            .put("subject", "تجربة").put("body", "نص الرسالة"), "ar")
        assertTrue(preview.contains("الإجراء: إرسال بريد إلكتروني"))
        assertTrue(preview.contains("سيُرسَل هذا البريد باسمك فور موافقتك"))
        assertTrue(preview.contains("إلى: a@b.com"))
        assertTrue(preview.contains("الموضوع: تجربة") && preview.contains("النص: نص الرسالة"))
        assertFalse(preview.contains("Gmail API"))
    }

    @Test fun anEnglishSendKeepsItsFieldNamesAndStatesIrreversibility() {
        val review = ComposioClient.Reviewed("fixture", "GMAIL_SEND_EMAIL", "gmail", "x",
            ComposioGate.Tier.STRICT, emptyList(), "v1", false)
        val preview = ComposioApprovalPreview.text(review, JSONObject().put("recipient_email", "a@b.com"), "en")
        assertTrue(preview.contains("cannot be recalled") && preview.contains("recipient_email: a@b.com"))
    }
}
