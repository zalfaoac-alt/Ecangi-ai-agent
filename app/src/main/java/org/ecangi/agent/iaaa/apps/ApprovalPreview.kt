package org.ecangi.agent.iaaa.apps

import org.json.JSONObject

interface ApprovalPreview {
    /** The complete target and content, not an excerpt. The gate enforces the UI size limit. */
    fun preview(arguments: JSONObject): PendingPreview
}

data class PendingPreview(val target: String, val text: String)
