package org.ecangi.agent.iaaa.apps

import org.json.JSONObject

interface ApprovalPreview {
    fun preview(arguments: JSONObject): PendingPreview
}

data class PendingPreview(val target: String, val text: String)
