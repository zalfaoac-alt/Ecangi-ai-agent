package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.StepVerifier.Status

/**
 * Stage 3 T5 (execution verification on the chat path): the answer may say "done" only when the tool's own output
 * proves it. After every chat turn the actions really taken are checked with [StepVerifier] (the same rules as long
 * tasks) and a status line is added under the answer: a failed action is always shown; an action that ran without
 * proof is shown when the answer claims it was done. Zero model calls.
 */
object ActionHonesty {
    data class Item(val tool: String, val status: Status, val reason: String)

    /** "Done"-type claims in the five registers he uses. */
    private val CLAIM = Regex("(?iu)(?<!\\p{L})(?:تم[ّ]?|تمت|أنجزت|انجزت|حفظت|أرسلت|ارسلت|بعثت|نقلت|حذفت|مسحت|خلص|خلصت|عملت|" +
        "done|saved|sent|moved|deleted|created|completed|finished|scheduled|fait|enregistr\\p{L}*|envoy\\p{L}*|" +
        "supprim\\p{L}*|déplac\\p{L}*|créé\\p{L}*|programm\\p{L}*|5alas|5lso|3melt|3amalt|tamm|ba3att|7fazt)(?!\\p{L})")

    fun claimsDone(answer: String) = CLAIM.containsMatchIn(answer)

    /** Actions (not readings) whose success is not proven, one per tool and outcome. */
    fun unproven(records: List<ToolExecutionRecord>): List<Item> = records
        .filter { ExecutionPolicy.consequential(it.name) }
        .map { r -> StepVerifier.verify(r.name, r.success, r.output).let { Item(r.name, it.status, it.reason.take(120)) } }
        .filter { it.status != Status.VERIFIED }
        .distinctBy { it.tool to it.status }

    fun footer(records: List<ToolExecutionRecord>, answer: String, lang: String): String? {
        val claimed = claimsDone(answer)
        val items = unproven(records).filter { it.status == Status.FAILED || claimed }
        if (items.isEmpty()) return null
        return items.joinToString("\n", prefix = header(lang) + "\n") { line(it, lang) }
    }

    private fun header(lang: String) = when (lang) {
        "ar" -> "⚠️ ما جرى فعلاً:"; "fr" -> "⚠️ Ce qui s'est réellement passé :"; else -> "⚠️ What actually happened:"
    }

    private fun line(i: Item, lang: String): String = if (i.status == Status.FAILED) when (lang) {
        "ar" -> "✗ لم يتمّ «${i.tool}» — ${i.reason}"; "fr" -> "✗ « ${i.tool} » n'a pas abouti — ${i.reason}"
        else -> "✗ «${i.tool}» did not succeed — ${i.reason}"
    } else when (lang) {
        "ar" -> "? «${i.tool}» نُفّذ بلا خطأ، لكن لا دليل مستقلاً على النتيجة — تحقّق بنفسك."
        "fr" -> "? « ${i.tool} » exécuté sans erreur, mais sans preuve du résultat — vérifiez."
        else -> "? «${i.tool}» ran without an error, but there is no independent proof of the result — please check."
    }

    /** Adds the status under the answer wherever the answer is drawn (plain text, cited view, legacy lines). */
    fun attach(reply: ChatTurn.Reply, records: List<ToolExecutionRecord>, question: String): ChatTurn.Reply {
        val text = footer(records, reply.message.content, ToolLimitEnding.languageOf(question.ifBlank { reply.message.content }))
            ?: return reply
        val cited = reply.cited?.let { it.copy(segments = it.segments +
            CitedAnswerVerifier.Segment(text, CitedAnswerVerifier.Status.PLAIN, emptyList(), null)) }
        return reply.copy(
            message = reply.message.copy(content = reply.message.content.trimEnd() + "\n\n" + text,
                verification = if (cited != null) VerificationCodec.encode(cited) else reply.message.verification),
            lines = reply.lines?.plus(AnswerSourceFlow.Line(text, AnswerSourceFlow.Status.UNVERIFIED, type = "action")),
            cited = cited)
    }
}
