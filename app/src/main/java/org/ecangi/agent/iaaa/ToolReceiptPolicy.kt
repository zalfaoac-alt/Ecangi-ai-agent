package org.ecangi.agent.iaaa

import org.json.JSONObject

/** A syntactically valid JSON receipt may still describe an unsuccessful action. */
object ToolReceiptPolicy {
    private val failedStatuses = setOf(
        "APP_NOT_FOUND", "APP_AMBIGUOUS", "APP_NOT_VISIBLE_OR_NOT_INSTALLED",
        "ACCESSIBILITY_NOT_ENABLED", "NO_ACTIVE_WINDOW", "NO_ACTIVE_WINDOW_OR_ANDROID_RESTRICTED",
        "ACTIVE_APP_MISMATCH", "TARGET_NOT_FOUND", "ANDROID_ACTION_REJECTED",
        "OWNER_TOUCH_ABORTED", "SENSITIVE_APP_BLOCKED", "NO_SEARCH_PROVIDER_AVAILABLE",
        "INVALID_REQUEST_URL", "NOT_EXECUTED", "FAILED", "DENIED"
    )

    fun isFailure(toolName: String, output: String): Boolean {
        val json = runCatching { JSONObject(output) }.getOrNull() ?: return false
        val status = json.optString("status").uppercase()
        if (status in failedStatuses || status.startsWith("ERROR_") ||
            status.startsWith("FAILED_")) return true
        if (toolName == "search_and_index_public_web") {
            val inspected = json.optJSONArray("inspectedSources")?.length() ?: 0
            val leads = json.optJSONArray("results")?.length() ?: 0
            return inspected == 0 && leads == 0
        }
        if (toolName == "web_search")
            return (json.optJSONArray("results")?.length() ?: 0) == 0
        if (toolName == "resolve_installed_app")
            return status != "FOUND"
        return false
    }
}
