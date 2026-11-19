package org.ecangi.agent.iaaa

import org.json.JSONObject

/**
 * بوابة القرار المبسطة للوكيل الشخصي.
 * القاعدة 0.10: موافقة فقط على ما يمس المال أو ما لا رجعة فيه.
 * لا يوجد TrustLevel. لا يوجد TrustLedger. لا يوجد L0-L6.
 */
class SovereignGate(
    private val approvalHandler: ApprovalHandler
) {
    interface ApprovalHandler {
        suspend fun requestApproval(reason: String): Boolean
    }

    enum class Category {
        READ, NETWORK, CREATE,
        OVERWRITE, DELETE, MONEY, PUBLISH
    }

    data class ToolPolicy(
        val name: String,
        val category: Category,
        val reason: String = ""
    )

    sealed class Decision {
        object Allow : Decision()
        data class RequireApproval(val reason: String) : Decision()
    }

    private val policies: Map<String, ToolPolicy> = mapOf(
        "arithmetic" to ToolPolicy("arithmetic", Category.READ),
        "read_saved_file" to ToolPolicy("read_saved_file", Category.READ),
        "read_file" to ToolPolicy("read_file", Category.READ),
        "web_search" to ToolPolicy("web_search", Category.NETWORK),
        "save_to_file" to ToolPolicy("save_to_file", Category.CREATE),
        "overwrite_file" to ToolPolicy("overwrite_file", Category.OVERWRITE, "سيستبدل ملفاً موجوداً"),
        "delete_file" to ToolPolicy("delete_file", Category.DELETE, "حذف لا رجعة فيه"),
        "send_payment" to ToolPolicy("send_payment", Category.MONEY, "فعل مالي"),
        "publish" to ToolPolicy("publish", Category.PUBLISH, "نشر لا رجعة فيه")
    )

    suspend fun decide(toolName: String, args: JSONObject? = null): Decision {
        val policy = policies[toolName]
            ?: return Decision.RequireApproval("أداة غير معروفة: $toolName")
        return when (policy.category) {
            Category.READ, Category.NETWORK, Category.CREATE -> Decision.Allow
            else -> Decision.RequireApproval(policy.reason.ifBlank { "يحتاج موافقة" })
        }
    }

    suspend fun executeIfApproved(
        toolName: String,
        args: JSONObject? = null,
        action: suspend () -> Unit
    ): Boolean {
        return when (val d = decide(toolName, args)) {
            is Decision.Allow -> { action(); true }
            is Decision.RequireApproval -> {
                if (approvalHandler.requestApproval(d.reason)) {
                    action(); true
                } else false
            }
        }
    }
}
