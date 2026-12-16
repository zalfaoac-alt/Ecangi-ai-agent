package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.ToolLimitEnding
import org.json.JSONObject

/** Pure text and data helpers for Gmail intent answers. */
internal object GmailIntentText {
    // Keep exact UTC timestamps inside the native evidence; the terminal model sees the owner's local time only.
    private val identifiers = listOf("message_id", "thread_id", "reply_address", "messageTimestamp")

    fun withoutIdentifiers(data: JSONObject): JSONObject = JSONObject(data.toString()).apply {
        strip(this)
        val rows = optJSONArray("messages")
        if (rows != null) for (i in 0 until rows.length()) rows.optJSONObject(i)?.let(::strip)
    }

    private fun strip(row: JSONObject) = identifiers.forEach { row.remove(it) }

    fun limited(data: JSONObject): Boolean {
        val rows = data.optJSONArray("messages")
        val rowLimited = rows != null && (0 until rows.length()).any { i ->
            rows.optJSONObject(i)?.let { it.optBoolean("body_truncated") || it.optBoolean("body_unavailable") } == true
        }
        return data.optBoolean("body_truncated") || data.optBoolean("body_unavailable") ||
            data.optInt("omitted") > 0 || data.optBoolean("more") || rowLimited
    }

    fun errorCode(receipt: JSONObject?): String? =
        receipt?.optJSONObject("error")?.optString("code")?.takeIf(ComposioClient::id)

    fun local(question: String, ar: String, fr: String, en: String) =
        when (ToolLimitEnding.languageOf(question)) {
            "ar" -> ar
            "fr" -> fr
            else -> en
        }
}
