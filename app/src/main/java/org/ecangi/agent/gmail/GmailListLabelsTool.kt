package org.ecangi.agent.gmail

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

/** Discover usable Gmail label identifiers before owner-approved reclassification. */
class GmailListLabelsTool(private val api: GmailApi = GmailApi()) : NativeTool {
    override val definition = ToolDefinition(
        "gmail_list_labels",
        "List Gmail label identifiers and names for the account authorized via Google OAuth2. " +
            "Read-only; labels are not created or modified.",
        JSONObject("""{"type":"object","properties":{},"required":[],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 0)
        val result = api.get("/labels")
        val rows = result.optJSONArray("labels") ?: JSONArray()
        val items = JSONArray()
        for (i in 0 until minOf(rows.length(), 100)) {
            val label = rows.optJSONObject(i) ?: continue
            items.put(JSONObject().put("id", label.optString("id"))
                .put("name", label.optString("name").take(100))
                .put("type", label.optString("type")))
        }
        return JSONObject().put("state", "GMAIL_READ_ONLY").put("labels", items)
            .put("note", "No Gmail labels were modified.").toString()
    }
}
