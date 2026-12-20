package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolExecutionRecord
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
        val head = "External tool / أداة خارجية / Outil externe: " +
            json.optString("server").ifBlank { "?" } + " › " + json.optString("tool").ifBlank { record.name }
        return if (record.name == "mcp_add_server") head + "\n" + addStatus(json) else callLines(json, head)
    }

    private fun callLines(json: JSONObject, head: String): String? {
        val status = json.optString("native_status").ifBlank { null } ?: return null
        val lines = mutableListOf(head, statusLine(status, json.optString("error_code")))
        if (json.optString("untrusted_server_text").isNotEmpty()) {
            lines += "Server text, not verified / نص الخادم غير موثّق / Texte du serveur non vérifié:"
            lines += ReceiptText.safe(json.optString("untrusted_server_text"), SERVER_TEXT_SHOWN)
        }
        if (json.optBoolean("truncated"))
            lines += "Cut: ${json.optInt("full_length")} chars in the full answer / مقتطع / tronqué"
        if (json.optBoolean("unsupported_content"))
            lines += "Content Eagle cannot show / محتوى غير مدعوم / contenu non pris en charge"
        return lines.joinToString("\n")
    }

    private fun addStatus(json: JSONObject): String =
        "Saved: ${json.optBoolean("saved")}, checked: ${json.optBoolean("checked")} (${json.optString("status")}) / " +
            "حُفظ: ${json.optBoolean("saved")}، فُحص: ${json.optBoolean("checked")} / " +
            "enregistré: ${json.optBoolean("saved")}, vérifié: ${json.optBoolean("checked")}"

    private fun statusLine(status: String, code: String) = when (status) {
        "SENT_REPLY_RECEIVED_EFFECT_UNVERIFIED" ->
            "Sent, and the server replied. Eagle cannot verify any effect. / " +
                "أُرسل وردّ الخادم؛ لا يستطيع إيجل التحقق من الأثر. / " +
                "Envoyé, le serveur a répondu; Eagle ne peut pas vérifier l'effet."
        "SERVER_REPORTED_ERROR" ->
            "Sent; the server reported an error. / أُرسل وأبلغ الخادم عن خطأ. / " +
                "Envoyé; le serveur a signalé une erreur."
        "OUTCOME_UNKNOWN" ->
            "Result UNKNOWN: it may or may not have happened. It will not be repeated; check at the other end. / " +
                "النتيجة مجهولة؛ قد يكون نُفّذ وقد لا يكون، ولن يُكرَّر. تحقّق من الطرف الآخر. / " +
                "Résultat INCONNU; il ne sera pas répété. Vérifiez de l'autre côté."
        else -> "Not sent or refused ($code). / لم يُرسل أو رُفض. / Non envoyé ou refusé."
    }
}
