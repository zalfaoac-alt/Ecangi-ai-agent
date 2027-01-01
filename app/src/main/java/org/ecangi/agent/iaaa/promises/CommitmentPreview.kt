package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.apps.ApprovalPreview
import org.ecangi.agent.iaaa.apps.PendingPreview
import org.json.JSONObject

/** The commitment itself in the approval window: who, what and when, instead of its internal code. */
internal class CommitmentPreview(private val find: (String) -> PromiseRecord?) : ApprovalPreview {
    override fun preview(arguments: JSONObject): PendingPreview {
        val whole = PendingPreview(CommitmentModule.DECIDE, arguments.toString())
        val found = find(arguments.optString("id")) ?: return whole
        val shown = JSONObject().put("person", found.counterpartyName).put("title", found.what)
        found.due?.let { shown.put("date", it.toString()) }
        // The model's own fields follow, all of them; only the code is replaced by the words above.
        arguments.keys().forEach { key -> if (key != "id") shown.put(key, arguments.get(key)) }
        return PendingPreview(CommitmentModule.DECIDE, shown.toString())
    }

    companion object {
        fun of(tool: String, context: android.content.Context): ApprovalPreview? =
            if (tool != CommitmentModule.DECIDE) null
            else CommitmentPreview { id ->
                CommitmentRuntime.get(context).register.load().firstOrNull { it.id == id }
            }
    }
}
