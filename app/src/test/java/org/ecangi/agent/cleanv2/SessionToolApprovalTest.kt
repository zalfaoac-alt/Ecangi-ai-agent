package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionToolApprovalTest {

    private fun call(name: String) = NativeToolCall("id-$name", name, "{}")

    @Test fun rejectsUnknownTool() = runBlocking {
        val approval = SessionToolApproval()
        val result = approval.approved(call("mystery_tool"), JSONObject())
        assertFalse(result)
    }

    // ملاحظة: لا يمكن اختبار الموافقة الإيجابية بسهولة لأنها تنتظر
    // قرار المستخدم عبر CompletableDeferred + StateFlow.
    // الاختبار الكامل يحتاج instrumented test أو adapter وهمي.
    // هذا الاختبار يغطي الحالة الأساسية: الرفض التلقائي للأدوات غير المعروفة.
}
