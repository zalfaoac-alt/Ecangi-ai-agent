package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

/** Overlay has no trusted consent surface. Never turn a refused action into a model success claim. */
internal object OverlayApprovalHandoff {
    private const val REQUIRED = "APPROVAL_REQUIRED_OR_DENIED"
    private val gated = setOf("save_to_file", "remember", "forget", "create_document", "web_search", "read_web_page")

    fun message(records: List<ToolExecutionRecord>): String? {
        val refused = records.any { record ->
            !record.success && record.name in gated && (
                record.output == REQUIRED || record.output == ActionPolicy.URL_NOT_ALLOWED ||
                    runCatching { JSONObject(record.output).optString("reason") == REQUIRED }.getOrDefault(false))
        }
        if (!refused) return null
        return "بقي إجراء يحتاج موافقتك ولم يُنفّذ. افتح تطبيق Eagle واطلب هذا الإجراء وحده لمراجعة التفاصيل؛ لا تُعِد الخطوات التي نُفِّذت."
    }
}
