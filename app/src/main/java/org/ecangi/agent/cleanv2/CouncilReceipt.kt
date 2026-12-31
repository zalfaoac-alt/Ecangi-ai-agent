package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ReceiptMarks
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.research.DeepResearchGate
import org.json.JSONObject

/**
 * The council's real answers and failures, written by the app from the tool's own receipt. The owner sees them whatever
 * the main model says afterwards: nothing here is chosen, summarised or left out by a model.
 */
internal object CouncilReceipt {
    private const val SEPARATOR = "\n\n"
    private const val MEMBER_SHOWN = 3_000

    /** Pure: the owner-facing block for every council call in [records]; empty when there was none. */
    fun block(records: List<ToolExecutionRecord>): String =
        records.mapNotNull {
            when (it.name) { "council_ask" -> render(it); in McpReceipt.TOOLS -> McpReceipt.render(it); else -> null }
        }.joinToString(SEPARATOR)

    /** What goes in front of the reply: the research notice, if any, then the council receipt. */
    fun notice(response: AgentAnswer): String =
        listOf(response.researchEvidence?.let(DeepResearchGate::notice).orEmpty(),
            ReceiptMarks.wrap(block(response.toolResults))).filter { it.isNotBlank() }.joinToString(SEPARATOR)

    private fun render(record: ToolExecutionRecord): String? {
        val json = runCatching { JSONObject(record.output) }.getOrNull() ?: return null   // refused before it ran
        val members = json.optJSONArray("members")
            ?: return refused(json.optString("error_code", "REFUSED"))
        val lines = mutableListOf(tr("مجلس النماذج"))
        for (i in 0 until members.length()) lines += member(members.getJSONObject(i))
        lines += tr("المحاولات والتكلفة: لم يعلنها المزوّدون")
        lines += tr("المقارنة: %s (الكلمات المشتركة %s%)",
            CouncilWords.verdict(json.optString("verdict")), json.optInt("shared_words_percent"))
        val only = json.optJSONObject("numbers_only_in")
        only?.keys()?.forEach { lines += tr("أرقام وردت في %s فقط: %s", it, only.optJSONArray(it)?.join(" · ")?.replace("\"", "")) }
        json.optJSONArray("comparison_limits")?.let { all -> (0 until all.length()).mapNotNull { CouncilWords.limit(all.optString(it)) } }
            ?.takeIf { it.isNotEmpty() }?.let { lines += tr("لم يُقارَن: %s", it.joinToString("; ")) }
        lines += tr("الاتفاق ليس دليلاً على الصحة")
        return lines.joinToString("\n")
    }

    private fun refused(code: String) =
        tr("مجلس النماذج: لم يُرسل شيء (%s)", CouncilWords.why(code))

    private fun member(m: JSONObject): String {
        val name = m.optString("name")
        val shown = m.optString("untrusted_answer").length
        if (!m.has("untrusted_answer")) return tr("• %s: فشل (%s)", name, CouncilWords.why(m.optString("error_code")))
        val cut = buildList {
            if (m.optBoolean("truncated")) add(tr("اقتُطع إلى %s من %s حرف", shown, m.optInt("full_length")))
            if (m.optBoolean("provider_cut")) add(tr("توقّف النموذج نفسه عند حده الأقصى"))
        }
        val flag = if (cut.isEmpty()) "" else " [${cut.joinToString("; ")}]"
        return "• $name$flag:\n${ReceiptText.safe(m.optString("untrusted_answer"), MEMBER_SHOWN)}"
    }
}


