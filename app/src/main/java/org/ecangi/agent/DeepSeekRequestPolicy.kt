package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject

/** DeepSeek JSON mode requires an explicit JSON instruction in the messages.
 * Keep the original user and system turns intact; add a narrowly scoped system instruction.
 */
internal object DeepSeekRequestPolicy {
    private const val JSON_INSTRUCTION =
        "Return a valid JSON object. For a user-facing answer use " +
        "{\"type\":\"final\",\"answer\":\"...\"}. For an authorized tool request use " +
        "{\"type\":\"tool\",\"tool\":\"tool_name\",\"arguments\":{}}. " +
        "Do not invent tool results. Do not output markdown fences."
    fun jsonMessages(turns: JSONArray): JSONArray {
        val messages = JSONArray().put(JSONObject().put("role", "system")
            .put("content", JSON_INSTRUCTION))
        for (i in 0 until turns.length()) {
            val message = turns.getJSONObject(i)
            messages.put(JSONObject().put("role", message.getString("role"))
                .put("content", message.getString("content")))
        }
        return messages
    }
}
