package org.ecangi.agent.execution

import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OwnerIntentPolicyTest {
    private fun call(tool: String) = NativeToolCall("t1", tool, "{}")

    @Test fun directArabicOwnerCommandsAuthorizeScopedOperations() {
        assertTrue(OwnerIntentPolicy.canExecuteInternal(
            "رتب الملفات في المجلد الذي اخترته", call("organize_authorized_folder"), JSONObject()))
        assertTrue(OwnerIntentPolicy.canExecuteInternal(
            "احذف الملفات داخل المجلد المحدد", call("delete_authorized_documents"), JSONObject()))
    }

    @Test fun modelCannotObtainWriteFromGenericHelpRequest() {
        assertFalse(OwnerIntentPolicy.canExecuteInternal(
            "هل يمكن أن تساعدني؟", call("delete_authorized_documents"), JSONObject()))
        assertFalse(OwnerIntentPolicy.canExecuteInternal(
            "Check my photos", call("delete_authorized_documents"), JSONObject()))
    }

    @Test fun paymentAndExternalCommitmentsAreGatedButResearchAndLocalReportsAreNot() {
        assertTrue(OwnerIntentPolicy.requiresTwoStep(
            "Please pay this invoice", "financial_transaction"))
        assertTrue(OwnerIntentPolicy.requiresTwoStep(
            "Send this message", "send_sms"))
        assertTrue(OwnerIntentPolicy.requiresTwoStep(
            "Draft an external letter", "draft_email"))
        assertFalse(OwnerIntentPolicy.requiresTwoStep(
            "Analyze investment opportunities", "save_to_file"))
        assertTrue(OwnerIntentPolicy.canExecuteInternal(
            "احفظ الفاتورة المالية", call("save_to_file"), JSONObject()))
        assertTrue(OwnerIntentPolicy.canExecuteInternal(
            "Categorize my mail by labels", call("gmail_modify_labels"), JSONObject()))
        assertFalse(OwnerIntentPolicy.canExecuteInternal(
            "Buy and pay", call("accessibility_one_action"),
            JSONObject().put("action", "click").put("locator", "Pay now")))
    }

    @Test fun deletingOneFileBindsToExactFilename() {
        assertFalse(OwnerIntentPolicy.canExecuteInternal("delete a file",
            call("delete_saved_file"), JSONObject().put("filename", "other.txt")))
        assertTrue(OwnerIntentPolicy.canExecuteInternal("delete report.txt",
            call("delete_saved_file"), JSONObject().put("filename", "report.txt")))
    }
}
