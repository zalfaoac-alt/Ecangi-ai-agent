package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject

/** Only display metadata crosses this projection; raw payload, tokens and attachment IDs never do. */
internal object GmailAttachmentProjection {
    fun metadata(message: JSONObject): JSONArray {
        val result = JSONArray()
        // Document order: a stack with children pushed in reverse, so nested files keep their place in the mail.
        val pending = ArrayDeque<JSONObject>()
        message.optJSONObject("payload")?.let(pending::addFirst)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < MAX_PROJECTED_PARTS) {
            val part = pending.removeFirst()
            val name = (part.opt("filename") as? String)?.map {
                if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it
            }?.joinToString("")?.trim()?.take(DISPLAY_NAME_MAX_CHARS)
            val size = (part.optJSONObject("body")?.opt("size") as? Number)?.toLong()?.takeIf { it >= 0 }
            if (!name.isNullOrBlank() && size != null)
                result.put(JSONObject().put("filename", name).put("size", size))
            part.optJSONArray("parts")?.let { parts ->
                for (i in parts.length() - 1 downTo 0) parts.optJSONObject(i)?.let(pending::addFirst)
            }
        }
        return result
    }
}

private const val DISPLAY_NAME_MAX_CHARS = 255
private const val MAX_PROJECTED_PARTS = 10000
