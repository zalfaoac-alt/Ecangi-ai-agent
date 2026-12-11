package org.ecangi.agent.iaaa.composio

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal object GmailBodySummary {
    const val SLUG = "GMAIL_FETCH_MESSAGE_BY_MESSAGE_ID"
    private const val MAX_CHARS = 12_000

    fun project(raw: JSONObject, requested: String): JSONObject {
        val item = raw.optJSONObject("message") ?: raw.optJSONObject("email") ?: raw
        val id = item.optString("messageId", item.optString("id"))
        if (id.isNotEmpty() && id != requested) return JSONObject()
        val body = sequenceOf("messageText", "textPlain", "text", "body")
            .mapNotNull { key -> (item.opt(key) as? String)?.takeIf { it.isNotBlank() } }
            .firstOrNull() ?: mime(item.optJSONObject("payload"), "text/plain", 0)
                ?: (item.opt("messageHtml") as? String)?.let(::html)
                ?: mime(item.optJSONObject("payload"), "text/html", 0)?.let(::html)
                ?: return JSONObject()
        return JSONObject().put("untrusted_body", body.take(MAX_CHARS)).put("truncated", body.length > MAX_CHARS)
    }

    private fun html(value: String): String = org.jsoup.Jsoup.parse(value).let { doc ->
        doc.select("script,style,template").remove()
        doc.select("a[href]").forEach { anchor ->
            val href = anchor.attr("href")
            if (href.startsWith("https://", true) || href.startsWith("http://", true)) anchor.appendText(" ($href)")
        }
        doc.text()
    }

    private fun mime(part: JSONObject?, type: String, depth: Int): String? {
        if (part == null || depth > 8) return null
        if (part.optString("mimeType") == type) {
            val value = part.optJSONObject("body")?.optString("data") ?: return null
            if (value.length > 160_000) return null
            return try { String(Base64.getUrlDecoder().decode(value), Charsets.UTF_8).takeIf { it.isNotBlank() } }
            catch (_: IllegalArgumentException) { null }
        }
        val parts = part.optJSONArray("parts") ?: JSONArray()
        return (0 until minOf(parts.length(), 32)).firstNotNullOfOrNull { mime(parts.optJSONObject(it), type, depth + 1) }
    }
}
