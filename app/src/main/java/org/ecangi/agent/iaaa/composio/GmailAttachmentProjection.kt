package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject

/** Only display metadata crosses this projection; raw payload, tokens and attachment IDs never do. */
internal object GmailAttachmentProjection {
    fun metadata(message: JSONObject): JSONArray {
        val result = JSONArray()
        val pending = ArrayDeque<JSONObject>()
        message.optJSONObject("payload")?.let(pending::addLast)
        while (pending.isNotEmpty()) {
            val part = pending.removeFirst()
            val name = (part.opt("filename") as? String)?.map {
                if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it
            }?.joinToString("")?.trim()?.take(DISPLAY_NAME_MAX_CHARS)
            val size = (part.optJSONObject("body")?.opt("size") as? Number)?.toLong()?.takeIf { it >= 0 }
            if (!name.isNullOrBlank() && size != null)
                result.put(JSONObject().put("filename", name).put("size", size))
            val parts = part.optJSONArray("parts") ?: continue
            for (i in 0 until parts.length()) parts.optJSONObject(i)?.let(pending::addLast)
        }
        return result
    }
}

private const val DISPLAY_NAME_MAX_CHARS = 255
