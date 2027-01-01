package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/**
 * Correspondence history, follow-up and awaiting-reply views. The list is read through the ordinary guarded Gmail
 * list tool; the figures below are counted locally from what Gmail returned and never sent to a model.
 */
internal object GmailInsight {
    private val kinds = setOf("history", "followup", "awaiting")

    fun kindOf(proposal: NativeToolCall): String? =
        if (proposal.name != GmailIntentExecution.NAME) null
        else GmailIntentLookup.parse(proposal.arguments)?.optString("kind")?.takeIf { it in kinds }

    fun finish(proposal: NativeToolCall, record: ToolExecutionRecord, end: GmailEnding, zone: ZoneId): AgentAnswer? {
        val kind = kindOf(proposal)
        val receipt = if (kind == null) null else GmailReadSummary.receipt(record)
        if (kind == null || receipt == null) return null
        val list = GmailReadSummary.localText(receipt, end.question, zone)
        val notes = analysis(kind, rows(receipt), end.question, zone)
        val content = if (notes.isEmpty()) list else list + "\n\n" + notes
        val text = if (end.envelope) JSONObject().put("mode", "chat").put("answer", content)
            .put("citations", JSONArray()).put("claimed_actions", JSONArray()).toString() else content
        val shown = end.records.map { if (it.id == record.id) it.copy(localConnectorSummary = content) else it }
        return AgentAnswer(text, shown, end.round)
    }

    private fun rows(receipt: JSONObject): List<JSONObject> {
        val array = receipt.optJSONObject("data")?.optJSONArray("messages") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    /** Counts only; empty when Gmail returned nothing. */
    fun analysis(kind: String, rows: List<JSONObject>, question: String, zone: ZoneId): String {
        val times = rows.mapNotNull { row ->
            runCatching { Instant.parse(row.optString("messageTimestamp")).atZone(zone).toLocalDate() }.getOrNull()
        }.sorted()
        val threads = rows.mapNotNull { it.optString("thread_id").takeIf(String::isNotBlank) }.distinct().size
        val unread = rows.count { it.opt("unread") == true }
        if (rows.isEmpty()) return ""
        val first = times.firstOrNull()?.toString() ?: "?"
        val last = times.lastOrNull()?.toString() ?: "?"
        val lines = mutableListOf(GmailIntentText.local(question,
            "الإحصاء: ${rows.size} رسالة في $threads محادثة، من $first إلى $last.",
            "Bilan : ${rows.size} messages dans $threads conversations, du $first au $last.",
            "Count: ${rows.size} messages in $threads conversations, from $first to $last."))
        if (unread > 0) lines += GmailIntentText.local(question, "غير مقروءة: $unread.", "Non lus : $unread.",
            "Unread: $unread.")
        lines += note(kind, question)
        return lines.filter { it.isNotEmpty() }.joinToString("\n")
    }

    private fun note(kind: String, question: String): String = when (kind) {
        "awaiting" -> GmailIntentText.local(question,
            "لا يُظهر Gmail هنا إن كان قد رُدّ عليها؛ افتح المحادثة للتحقق.",
            "Gmail n’indique pas ici si elles ont reçu une réponse ; ouvrez la conversation pour vérifier.",
            "Gmail does not show here whether these were answered; open a conversation to check.")
        "followup" -> GmailIntentText.local(question,
            "هذه رسائل غير مقروءة حديثة؛ قل لي أيها تريد فتحه أو الرد عليه.",
            "Ce sont les messages récents non lus ; dites-moi lequel ouvrir ou traiter.",
            "These are recent unread messages; tell me which to open or answer.")
        else -> ""
    }
}
