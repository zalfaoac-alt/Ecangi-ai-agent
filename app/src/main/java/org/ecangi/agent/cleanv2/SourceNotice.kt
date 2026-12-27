package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.CopiedText
import org.ecangi.agent.iaaa.cite.SourceDisagreement
import org.ecangi.agent.iaaa.cite.SourceGroups
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.ecangi.agent.iaaa.governance.ResultPrivacy

/**
 * What the finished answer still has to say about its own origin: a long passage that stayed word for word after the
 * revision (SRC-14) and private material beside published pages (SRC-11). Both are read from this turn's own receipts.
 */
internal object SourceNotice {
    fun attach(reply: ChatTurn.Reply, records: List<ToolExecutionRecord>, question: String): ChatTurn.Reply {
        val cited = reply.cited?.takeIf { reply.message.unverifiedLabel == null } ?: return reply
        val copied = CopiedText.find(cited.plainText, AnswerSourceFlow().sessionSources(records))
        val own = cited.mode == CitedAnswerVerifier.Mode.RESEARCH && records.any(::heldPrivate)
        return if (copied.isEmpty() && !own) reply else noted(reply, cited, own, if (copied.isEmpty()) "" else "\n\n" +
            words(copied, SourceDisagreement.addresses(records), ToolLimitEnding.languageOf(question.ifBlank { reply.message.content })))
    }

    private fun noted(reply: ChatTurn.Reply, cited: CitedAnswerVerifier.Result, own: Boolean, note: String): ChatTurn.Reply {
        val result = cited.copy(answer = if (note.isEmpty()) cited.answer else cited.answer.ifBlank { cited.plainText } + note, usedPrivate = own)
        return reply.copy(cited = result, message = reply.message.copy(content = reply.message.content + note,
            verification = VerificationCodec.encode(result)))
    }

    private fun heldPrivate(r: ToolExecutionRecord): Boolean = r.success && ResultPrivacy.mayHoldPrivate(r.name) &&
        (r.name != "recall" || MemoryAnswerLabel.hasMemoryReceipt(r))

    private fun words(copied: List<CopiedText.Copy>, urls: Map<String, String>, language: String): String {
        val sites = copied.map { SourceGroups.site(urls[it.sourceId].orEmpty()) }.filter { it.isNotEmpty() }.distinct()
            .joinToString(if (language == "ar") "، " else ", ")
        return when (language) {
            "ar" -> "في هذا الجواب نص طويل منقول حرفياً" + (if (sites.isEmpty()) "" else " من $sites") + "، وحقوقه لصاحبه."
            "fr" -> "Cette réponse reprend mot pour mot un long passage" + (if (sites.isEmpty()) "" else " de $sites") + " ; il appartient à son auteur."
            else -> "This answer repeats a long passage word for word" + (if (sites.isEmpty()) "" else " from $sites") + "; it belongs to its author."
        }
    }
}
