package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.mcp.McpLabels
import org.json.JSONObject

/**
 * What Eagle itself knows about a call to an outside tool server, written by the app from the tool's own receipt.
 * It never says an effect happened: at most that a request was sent and the server answered.
 */
internal object McpReceipt {
    val TOOLS = setOf("mcp_act", "mcp_read", "mcp_add_server")
    private const val SERVER_TEXT_SHOWN = 1_500

    fun render(record: ToolExecutionRecord): String? {
        val json = runCatching { JSONObject(record.output) }.getOrNull() ?: return null
        val head = tr("أداة خارجية: ") +
            json.optString("server").ifBlank { "?" } + " › " + json.optString("tool").ifBlank { record.name }
        return if (record.name == "mcp_add_server") head + "\n" + addStatus(json) else callLines(json, head)
    }

    private fun callLines(json: JSONObject, head: String): String? {
        val status = json.optString("native_status").ifBlank { null } ?: return null
        val lines = mutableListOf(head, statusLine(status, json.optString("error_code")))
        if (json.optString("untrusted_server_text").isNotEmpty()) {
            lines += tr("نص الخادم، غير موثّق:")
            lines += ReceiptText.safe(json.optString("untrusted_server_text"), SERVER_TEXT_SHOWN)
        }
        if (json.optBoolean("truncated"))
            lines += tr("مقتطع: الجواب الكامل %s حرف", json.optInt("full_length"))
        if (json.optBoolean("unsupported_content"))
            lines += tr("محتوى لا يستطيع إيجل عرضه")
        return lines.joinToString("\n")
    }

    private fun addStatus(json: JSONObject): String = when {
        !json.optBoolean("saved") -> tr("لم يُضف الخادم: %s", why(json.optString("error_code")))
        json.optBoolean("checked") -> tr("أُضيف الخادم وفُحص.")
        else -> tr("أُضيف الخادم، ولم ينجح فحصه: %s", why(json.optString("status")))
    }

    private fun why(code: String): String = McpLabels.error(code.ifBlank { null }, java.util.Locale.getDefault().language).orEmpty()

    private fun statusLine(status: String, code: String) = when (status) {
        "SENT_REPLY_RECEIVED_EFFECT_UNVERIFIED" -> tr("أُرسل وردّ الخادم؛ لا يستطيع إيجل التحقق من الأثر.")
        "SERVER_REPORTED_ERROR" -> tr("أُرسل وأبلغ الخادم عن خطأ.")
        "OUTCOME_UNKNOWN" -> tr("النتيجة مجهولة: قد يكون نُفّذ وقد لا يكون. لن يُكرَّر؛ تحقّق من الطرف الآخر.")
        else -> tr("لم يُرسل أو رُفض: %s", why(code))
    }
}
