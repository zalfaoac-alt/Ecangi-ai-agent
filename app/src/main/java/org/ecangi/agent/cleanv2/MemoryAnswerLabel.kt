package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.json.JSONObject

/** Source label describes an observed successful memory read, not verification of every claim. */
internal object MemoryAnswerLabel {
    private fun hasMemoryReceipt(record: ToolExecutionRecord): Boolean {
        if (record.name != "recall" || !record.success) return false
        val output = runCatching { JSONObject(record.output) }.getOrNull() ?: return false
        if (output.optString("status") != "ok") return false
        if (output.optString("outcome") !in setOf("", "FOUND", "PARTIAL")) return false
        return (output.optJSONArray("entries")?.length() ?: 0) > 0 ||
            (output.optJSONArray("related")?.length() ?: 0) > 0
    }

    fun attach(reply: ChatTurn.Reply, records: List<ToolExecutionRecord>, question: String): ChatTurn.Reply {
        val cited = reply.cited ?: return reply
        if (cited.mode != CitedAnswerVerifier.Mode.CHAT || reply.message.unverifiedLabel != null ||
            records.none(::hasMemoryReceipt)) return reply
        val result = cited.copy(memorySourceLanguage = ToolLimitEnding.languageOf(question.ifBlank { reply.message.content }))
        return reply.copy(message = reply.message.copy(verification = VerificationCodec.encode(result)), cited = result)
    }
}
