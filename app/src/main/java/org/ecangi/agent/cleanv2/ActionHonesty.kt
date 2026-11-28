package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.ecangi.agent.iaaa.phone.PhoneIntents

/**
 * Stage 3 T5 (execution verification on the chat path): what happened is decided from the tools' own outputs
 * ([StepVerifier], the rules of long tasks), never from the answer's wording. The wording only decides when a
 * "ran, but not proven" action must be pointed out. When the real status contradicts the answer — an action failed,
 * or the answer says something was done although no action ran at all — the status is shown FIRST, above the
 * answer (audit T5-001/002). Zero model calls.
 */
object ActionHonesty {
    data class Item(val tool: String, val status: Status, val reason: String)

    /** "Done"-type claims in the five registers he uses. */
    private val CLAIM = Regex("(?iu)(?<!\\p{L})[وف]?(?:تم[ّ]?|تمت|أنجزت|انجزت|حفظت|أرسلت|ارسلت|بعثت|نقلت|حذفت|مسحت|خلص|خلصت|عملت|" +
        "done|saved|sent|moved|deleted|created|completed|finished|scheduled|fait|enregistr\\p{L}*|envoy\\p{L}*|" +
        "supprim\\p{L}*|déplac\\p{L}*|créé\\p{L}*|programm\\p{L}*|5alas|5lso|3melt|3amalt|tamm|ba3att|7fazt)(?!\\p{L})")
    /** A negation just before the claim word ("لم يتمّ", "wasn't saved", "pas enregistré", "ma 3melt"). */
    private val NEGATION = Regex("(?iu)(?:(?<!\\p{L})(?:لم|لن|ما|مش|مو|ليس|لا|not|never|pas|jamais|ma|mesh|mish)|n['’]t)(?!\\p{L})[^.!؟?,،;\\n]{0,20}$")

    fun claimsDone(answer: String) = CLAIM.findAll(answer).any { m ->
        !NEGATION.containsMatchIn(answer.substring(maxOf(0, m.range.first - 24), m.range.first))
    }

    fun unproven(records: List<ToolExecutionRecord>): List<Item> = records
        .filter { ExecutionPolicy.consequential(it.name) }
        .map { r -> StepVerifier.verify(r.name, r.success, r.output).let { Item(r.name, it.status, it.reason.take(120)) } }
        .filter { it.status != Status.VERIFIED }
        .distinctBy { it.tool to it.status }

    data class Check(val text: String, val contradicts: Boolean)

    /** [asked] = his words asked for an action (so a bare "done" with no action is a false claim). */
    fun check(records: List<ToolExecutionRecord>, answer: String, lang: String, asked: Boolean): Check? {
        val claimed = claimsDone(answer)
        val acted = records.any { ExecutionPolicy.consequential(it.name) }
        if (claimed && asked && !acted) return Check(header(lang) + "\n" + noAction(lang), contradicts = true)
        val items = unproven(records).filter { it.status == Status.FAILED || it.status == Status.PARTIAL || claimed }
        if (items.isEmpty()) return null
        return Check(items.joinToString("\n", prefix = header(lang) + "\n") { line(it, lang) },
            contradicts = claimed && items.any { it.status == Status.FAILED || it.status == Status.PARTIAL })
    }

    fun footer(records: List<ToolExecutionRecord>, answer: String, lang: String, asked: Boolean = false): String? =
        check(records, answer, lang, asked)?.text

    private fun header(lang: String) = when (lang) {
        "ar" -> "⚠️ ما جرى فعلاً:"; "fr" -> "⚠️ Ce qui s'est réellement passé :"; else -> "⚠️ What actually happened:"
    }

    private fun noAction(lang: String) = when (lang) {
        "ar" -> "✗ لم يُنفَّذ أي إجراء في هذا الرد — ما يقوله الجواب عن «تمّ» غير صحيح. اطلبه مجدداً إن أردت."
        "fr" -> "✗ Aucune action n'a été exécutée dans cette réponse — ce qu'elle dit avoir fait n'a pas eu lieu."
        else -> "✗ No action was executed in this reply — what it says was done did not happen."
    }

    private fun line(i: Item, lang: String): String = when (i.status) {
        Status.FAILED -> when (lang) {
            "ar" -> "✗ لم يتمّ «${i.tool}» — ${i.reason}"; "fr" -> "✗ « ${i.tool} » n'a pas abouti — ${i.reason}"
            else -> "✗ «${i.tool}» did not succeed — ${i.reason}" }
        Status.PARTIAL -> when (lang) {
            "ar" -> "◐ «${i.tool}» تمّ جزئياً فقط — ${i.reason}"; "fr" -> "◐ « ${i.tool} » partiellement — ${i.reason}"
            else -> "◐ «${i.tool}» only partly done — ${i.reason}" }
        else -> when (lang) {
            "ar" -> "? «${i.tool}» نُفّذ بلا خطأ، لكن لا دليل مستقلاً على النتيجة — تحقّق بنفسك."
            "fr" -> "? « ${i.tool} » exécuté sans erreur, mais sans preuve du résultat — vérifiez."
            else -> "? «${i.tool}» ran without an error, but there is no independent proof of the result — please check." }
    }

    /** Adds the status where the answer is drawn (plain text, cited view, legacy lines): first when it contradicts. */
    fun attach(reply: ChatTurn.Reply, records: List<ToolExecutionRecord>, question: String): ChatTurn.Reply {
        val c = check(records, reply.message.content, ToolLimitEnding.languageOf(question.ifBlank { reply.message.content }),
            asked = PhoneIntents.anyAction(question)) ?: return reply
        val seg = CitedAnswerVerifier.Segment(c.text, CitedAnswerVerifier.Status.PLAIN, emptyList(), null)
        val cited = reply.cited?.let { it.copy(segments = if (c.contradicts) listOf(seg) + it.segments else it.segments + seg) }
        val line = AnswerSourceFlow.Line(c.text, AnswerSourceFlow.Status.UNVERIFIED, type = "action")
        val body = reply.message.content.trim()
        return reply.copy(
            message = reply.message.copy(content = if (c.contradicts) c.text + "\n\n" + body else body + "\n\n" + c.text,
                verification = if (cited != null) VerificationCodec.encode(cited) else reply.message.verification),
            lines = reply.lines?.let { if (c.contradicts) listOf(line) + it else it + line },
            cited = cited)
    }
}
