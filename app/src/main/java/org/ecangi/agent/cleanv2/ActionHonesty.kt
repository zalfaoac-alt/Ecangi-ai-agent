package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ExecutionOutcomeGuard
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.StepVerifier.Status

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

    fun claimsDone(answer: String) = CLAIM.findAll(answer).any { m -> !negated(answer, m.range.first) }

    private fun negated(text: String, at: Int) = NEGATION.containsMatchIn(text.substring(maxOf(0, at - 24), at))

    /**
     * Re-audit R-T5-01: a specific claim needs an action of the same kind ("sent" needs a sending action, "saved" a
     * saving one…), not just any action in the turn.
     */
    enum class Kind(val words: Regex, val tools: Regex) {
        SEND(Regex("(?iu)(?<!\\p{L})(?:[وف]?(?:أرسلت|ارسلت|بعثت|بعتت)\\p{L}{0,4}|sent|envoy\\p{L}*|ba3at\\p{L}{0,6})(?!\\p{L})"),
            Regex("compose_message|dial|photos_share|screen_(?:tap|type)")),
        SAVE(Regex("(?iu)(?<!\\p{L})(?:[وف]?حفظت\\p{L}{0,4}|saved|enregistr\\p{L}*|7fazt\\p{L}{0,4})(?!\\p{L})"),
            Regex("save_to_file|create_document|edit_document|" +
                "project_update|forecast_make|forecast_settle|person_page_write|model_use|remember|photos_edit|photos_copy|add_calendar_event")),
        MOVE(Regex("(?iu)(?<!\\p{L})(?:[وف]?نقلت\\p{L}{0,4}|moved|déplac\\p{L}*)(?!\\p{L})"), Regex("photos_move")),
        DELETE(Regex("(?iu)(?<!\\p{L})(?:[وف]?(?:حذفت|مسحت)\\p{L}{0,4}|deleted|supprim\\p{L}*)(?!\\p{L})"),
            Regex("photos_trash|cancel_schedule")),
        SCHEDULE(Regex("(?iu)(?<!\\p{L})[وف]?(?:scheduled|programm\\p{L}*|ذك[ّ]?رتك|ضبطت)(?!\\p{L})"),
            Regex("remind_at|schedule_daily|watch_start|set_alarm|set_timer|add_calendar_event|task_start|goal_plan"))
    }

    fun claimedKinds(answer: String): Set<Kind> = Kind.values().filter { k -> k.words.findAll(answer).any { !negated(answer, it.range.first) } }.toSet()

    fun unproven(records: List<ToolExecutionRecord>): List<Item> = ExecutionOutcomeGuard.assess(records)
        .map { Item(it.record.name, it.status, it.reason.take(120)) }
        .filter { it.status != Status.VERIFIED }
        .distinctBy { it.tool to it.status }

    data class Check(val text: String, val contradicts: Boolean, val outcomeUnconfirmed: Boolean = false)

    /** [asked] = his words asked for an action (so a bare "done" with no action is a false claim). */
    fun check(records: List<ToolExecutionRecord>, answer: String, lang: String, asked: Boolean): Check? {
        val claimed = claimsDone(answer)
        val actions = records.filter { ExecutionPolicy.consequential(it.name) }
        val actionContext = asked || actions.isNotEmpty()
        // Kinds of action the answer claims but that no action of that kind backs (a failed one counts as not done).
        fun of(k: Kind) = ExecutionOutcomeGuard.assess(actions).filter { k.tools.matches(it.record.name) }.map { it.status }
        // Kinds the answer claims that no PROVEN action of that kind backs; "ran but unproven" is told apart from
        // "none".
        val missing = if (!actionContext) emptyList() else claimedKinds(answer).filter { k -> of(k).none { it == Status.VERIFIED } }
        val lines = mutableListOf<String>()
        if (claimed && asked && actions.isEmpty()) lines += noAction(lang)
        else missing.forEach { k -> lines += if (of(k).any { it == Status.EXECUTED ||
            it == Status.UNCONFIRMED }) unprovenKind(k, lang) else noKind(k, lang) }
        val items = unproven(records).filter { it.status == Status.FAILED || it.status == Status.PARTIAL || it.status == Status.UNCONFIRMED || claimed }
        items.forEach { lines += line(it, lang) }
        if (lines.isEmpty()) return null
        return Check(lines.joinToString("\n", prefix = header(lang) + "\n"),
            contradicts = lines.size > items.size || items.any { it.status == Status.FAILED || it.status == Status.PARTIAL || it.status == Status.UNCONFIRMED },
            outcomeUnconfirmed = items.any { it.status == Status.UNCONFIRMED })
    }

    private fun what(k: Kind) = when (k) { Kind.SEND -> listOf("إرسال", "sent", "envoi"); Kind.SAVE -> listOf("حفظ",
        "saved", "enregistrement")
            Kind.MOVE -> listOf("نقل", "moved", "déplacement"); Kind.DELETE -> listOf("حذف", "deleted", "suppression")
            Kind.SCHEDULE -> listOf("جدولة/تذكير", "scheduled", "programmation") }

    /** Something of that kind ran but nothing proves the result (e.g. a message window opened; he presses Send). */
    private fun unprovenKind(k: Kind, lang: String): String { val what = what(k)
        return when (lang) {
            "ar" -> "? الجواب يقول إن «${what[0]}» تمّ؛ نُفّذت خطوة من هذا النوع لكن لا دليل على أن «${what[0]}» حصل فعلاً — تحقّق بنفسك."
            "fr" -> "? La réponse affirme un(e) ${what[2]} ; une action de ce type a eu lieu, sans preuve du résultat — vérifiez."
            else -> "? The answer says something was ${what[1]}; an action of that kind ran, but nothing proves it happened — please check."
        }
    }

    private fun noKind(k: Kind, lang: String): String { val what = what(k)
        return when (lang) {
            "ar" -> "✗ الجواب يقول إن «${what[0]}» تمّ، لكن لم تنجح أي عملية ${what[0]} في هذا الرد."
            "fr" -> "✗ La réponse affirme un(e) ${what[2]}, mais aucune action de ce type n'a réussi."
            else -> "✗ The answer says something was ${what[1]}, but no such action succeeded in this reply."
        }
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
        Status.FAILED -> if (i.reason.contains(org.ecangi.agent.iaaa.governance.ApprovalPolicy.DENIED_BY_OWNER)) when (lang) {
            "ar" -> "✋ رفضتَ «${i.tool}»، فلم يُنفَّذ شيء."
            "fr" -> "✋ Vous avez refusé « ${i.tool} » : rien n'a été fait."
            else -> "✋ You declined «${i.tool}», so nothing was done."
        } else if (i.reason == "APPROVAL_PREVIEW_TOO_LARGE") when (lang) {
            "ar" -> "✗ لم يُنفَّذ الإجراء: المعاينة الكاملة تتجاوز حدّ العرض الآمن. اطلب محتوى أقصر أو نطاقاً أضيق."
            "fr" -> "✗ Action non exécutée : l’aperçu complet dépasse la limite. Demandez un contenu plus court ou un périmètre plus restreint."
            else -> "✗ Action not executed: the full preview is too large. Request shorter content or a narrower scope."
        } else when (lang) {
            "ar" -> "✗ لم يتمّ «${i.tool}» — ${i.reason}"; "fr" -> "✗ « ${i.tool} » n'a pas abouti — ${i.reason}"
            else -> "✗ «${i.tool}» did not succeed — ${i.reason}" }
        Status.UNCONFIRMED -> unconfirmedAction(i, lang)
        Status.PARTIAL -> when (lang) {
            "ar" -> "◐ «${i.tool}» تمّ جزئياً فقط — ${i.reason}"; "fr" -> "◐ « ${i.tool} » partiellement — ${i.reason}"
            else -> "◐ «${i.tool}» only partly done — ${i.reason}" }
        else -> when (lang) {
            "ar" -> "? «${i.tool}» نُفّذ بلا خطأ، لكن لا دليل مستقلاً على النتيجة — تحقّق بنفسك."
            "fr" -> "? « ${i.tool} » exécuté sans erreur, mais sans preuve du résultat — vérifiez."
            else -> "? «${i.tool}» ran without an error, but there is no independent proof of the result — please check." }
    }

    private fun unconfirmedAction(i: Item, lang: String): String {
        val context = when (i.tool) {
            "photos_move" -> listOf("مكان الصور", "l’emplacement", "the destination")
            "remind_at", "schedule_daily", "cancel_schedule" -> listOf("الجدول", "la planification", "the schedule")
            else -> listOf("النتيجة", "le résultat", "the result")
        }
        return when (lang) {
            "ar" -> "? لم أتمكن من التحقق من نتيجة «${i.tool}». تحقّق من ${context[0]} قبل إعادة المحاولة."
            "fr" -> "? Résultat de « ${i.tool} » non confirmé. Vérifiez ${context[1]} avant de réessayer."
            else -> "? «${i.tool}» outcome unconfirmed: ${i.reason}. Check ${context[2]} before retrying."
        }
    }

    /**
     * Re-audit R-T5-02: the model's wording stays visible (nothing is silently rewritten) but is marked as unchecked.
     */
    private fun before(lang: String, unconfirmed: Boolean): String {
        if (unconfirmed) return when (lang) {
            "ar" -> "— ما كتبه إيجل قبل التحقق (نتيجة غير مؤكدة):"
            "fr" -> "— Texte écrit avant la vérification (résultat non confirmé) :"
            else -> "— What Eagle wrote before the check (outcome not confirmed):"
        }
        return when (lang) {
        "ar" -> "— ما كتبه إيجل قبل التحقق (فيه ما لا يطابق ما جرى):"; "fr" -> "— Texte écrit avant la vérification (contient une affirmation inexacte) :"
        else -> "— What Eagle wrote before the check (contains a claim that did not happen):"
        }
    }

    /** Only the checked action summary is spoken when the written reply also contains a contradicted or unconfirmed claim. */
    internal fun verifiedSpeech(written: String, lang: String): String? {
        if (!written.startsWith(header(lang))) return null
        return listOf(false, true).map { written.substringBefore("\n\n" + before(lang, it), "") }
            .firstOrNull(String::isNotEmpty)
    }


    /** Actual chat rendering uses only the native report, never the legacy wording heuristics. */
    fun attach(reply: ChatTurn.Reply, records: List<ToolExecutionRecord>, question: String): ChatTurn.Reply =
        withSignIn(connectorReply(guard(withOutputs(reply, records), records, question), records, question),
            records, question)

    /** An ended sign-in is said in Eagle's own words under the reply, whatever cause the model guessed. */
    private fun withSignIn(reply: ChatTurn.Reply, records: List<ToolExecutionRecord>,
        question: String): ChatTurn.Reply {
        val notice = org.ecangi.agent.iaaa.composio.SignInEnded.notice(records, question) ?: return reply
        val said = reply.message.content
        return reply.copy(message = reply.message.copy(
            content = listOf(said, notice).filter { it.isNotBlank() }.joinToString("\n\n")), lines = null)
    }

    private fun openedMail(reply: ChatTurn.Reply, opened: org.json.JSONObject, question: String): ChatTurn.Reply {
        val source = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)) { "ar" -> "من Gmail"; "fr" -> "Depuis Gmail"; else -> "From Gmail" }
        // Flagged as connector content: kept out of memory learning; the model can open the message again if asked.
        val content = if (reply.message.content.startsWith(source)) reply.message.content else source + "\n\n" + reply.message.content
        return reply.copy(message = reply.message.copy(content = content, verification = null,
            unverifiedLabel = null,
            rawReply = org.ecangi.agent.iaaa.composio.GmailReadSummary.openedHistory(opened),
            localConnectorResult = true), lines = null, cited = null)
    }

    private fun connectorReply(reply: ChatTurn.Reply, records: List<ToolExecutionRecord>,
        question: String): ChatTurn.Reply {
        for (record in records.asReversed()) {
            val receipt = org.ecangi.agent.iaaa.composio.GmailReadSummary.receipt(record) ?: continue
            val text = record.localConnectorSummary ?: org.ecangi.agent.iaaa.composio.GmailReadSummary.localText(
                receipt, question, java.time.ZoneId.systemDefault())
            return reply.copy(message = reply.message.copy(content = text, verification = null,
                rawReply = org.ecangi.agent.iaaa.composio.GmailReadSummary.listed(receipt,
                    java.time.ZoneId.systemDefault()),
                unverifiedLabel = null, localConnectorResult = true), lines = null, cited = null)
        }
        // Message/thread summary and hidden header/identifier context; do not retain the mail body in history.
        val opened = records.asReversed().firstNotNullOfOrNull(org.ecangi.agent.iaaa.composio.GmailReadSummary::openedReceipt)
        if (opened != null) return openedMail(reply, opened, question)
        // Other providers retain their existing native display path.
        val reads = ExecutionOutcomeGuard.assess(records)
            .filter { it.record.name == "composio_execute" && it.status == Status.EXECUTED }
            .mapNotNull { outcome -> runCatching { org.json.JSONObject(outcome.record.output) }.getOrNull() }
            .filter { it.opt("read_only") == true }
            // Gmail data the model summarised (one message, labels...) is shown as its answer, never as raw data.
            .filterNot { it.opt("toolkit") == "gmail" }
        if (reads.isNotEmpty()) {
            val payloads = reads.mapNotNull { receipt -> receipt.optJSONObject("data")?.let { data ->
                (if (reads.size == 1) "" else receipt.optString("toolkit") + ":\n") + org.ecangi.agent.cleanv2.components.ownerWords(data)
            } }
            val display = (listOf(reply.message.content) + payloads).joinToString("\n")
            return reply.copy(message = reply.message.copy(content = display, verification = null,
                unverifiedLabel = null),
                lines = null, cited = null)
        }
        val links = records.filter { it.name == "composio_connect" }
        val searches = records.filter { it.name == "composio_search" && it.success }
        val calls = records.filter { !it.success && (it.name == "composio_execute" || it.name.startsWith("gmail_")) }
        if (links.isEmpty() && searches.isEmpty() && calls.isEmpty()) return reply
        val ar = java.util.Locale.getDefault().language == "ar" ||
            org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question) == "ar"
        val status = searches.mapNotNull {
            org.ecangi.agent.iaaa.composio.ComposioModule.statusNotice(it.output, ar)
        }.ifEmpty { links.mapNotNull { org.ecangi.agent.iaaa.composio.ComposioModule.statusNotice(it.output, ar) } }
        val failures = links.mapNotNull {
            org.ecangi.agent.iaaa.composio.ComposioModule.linkFailureNotice(it.output, ar)
        }
        // A link already offered for renewal in this answer says it better.
        val ended = if (status.isNotEmpty()) emptyList() else calls.mapNotNull {
            org.ecangi.agent.iaaa.composio.ComposioModule.endedNotice(it.output, ar)
        }
        if (links.isEmpty() && status.isEmpty() && ended.isEmpty()) return reply
        val notice = (ended + status + failures).distinct().joinToString("\n")
        val usefulFallback = ExecutionOutcomeGuard.assess(records).isNotEmpty() ||
            records.any { it.name !in setOf("composio_connect", "composio_search", "think_deeply", "understand_request", "tool_find",
                "tool_details") && it.success }
        fun prefix(body: String) = listOf(notice, body).filter { it.isNotBlank() }.joinToString("\n\n")
        val cited = reply.cited?.takeIf { it.mode == CitedAnswerVerifier.Mode.RESEARCH && (notice.isBlank() ||
            usefulFallback) }
            ?.let { if (notice.isBlank()) it else it.copy(answer = prefix(it.answer.ifBlank { it.plainText })) }
        val content = if (notice.isNotBlank() && !usefulFallback) notice else prefix(reply.message.content)
        return reply.copy(message = reply.message.copy(content = content,
            verification = cited?.let(VerificationCodec::encode), unverifiedLabel = null), cited = cited,
            lines = reply.lines?.takeIf { notice.isBlank() })
    }

    /** Files saved by this reply travel with it, so the chat shows them as cards inside the reply. */
    internal fun withOutputs(reply: ChatTurn.Reply, records: List<ToolExecutionRecord>): ChatTurn.Reply {
        val files = ExecutionOutcomeGuard.savedFiles(records)
        val acted = ExecutionOutcomeGuard.assess(records).isNotEmpty()
        val m = reply.message
        // Owner's test (Dec 11 2026): no record ids in the text, and an action reply carries no "general answer" label.
        val tidy = m.copy(content = withoutIds(m.content), outputs = files.ifEmpty { m.outputs },
            unverifiedLabel = if (acted) null else m.unverifiedLabel)
        return if (tidy == m) reply else reply.copy(message = tidy)
    }

    private val SHORT_ID = Regex("\\b(?:note|fact|source|summary|project|record):[0-9a-fA-F]{6,}\\b")
    private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    /** Pure: removes internal record ids (and the bracket that only held one) from text meant for the owner. */
    fun withoutIds(text: String): String {
        if (!UUID.containsMatchIn(text) && !SHORT_ID.containsMatchIn(text)) return text
        return text.replace(Regex("\\s*[(（\\[][^()（）\\[\\]\\n]*?" + UUID.pattern + "[^()（）\\[\\]\\n]*?[)）\\]]"), "")
            .replace(Regex("\\s*(fact:)?" + UUID.pattern), "")
            .let { t -> t.replace(Regex("\\s*[(（][^()（）\\n]*?\\b(?:note|fact|source|summary|project|record):[0-9a-fA-F]{6,}\\b[^()（）\\n]*?[)）]"), "") }
            .replace(Regex("\\s*\\b(?:note|fact|source|summary|project|record):[0-9a-fA-F]{6,}\\b"), "")
            .replace(Regex(" +([.،,؛])"), "$1")
    }

    private fun guard(reply: ChatTurn.Reply, records: List<ToolExecutionRecord>, question: String): ChatTurn.Reply {
        if (ExecutionOutcomeGuard.alreadyRendered(records)) return reply
        if (ExecutionOutcomeGuard.assess(records).isEmpty()) return reply
        val body = reply.message.content
        val guarded = ExecutionOutcomeGuard.apply(org.ecangi.agent.iaaa.AgentAnswer(body, records, 0),
            records, records, question.ifBlank { body }, false).text
        if (guarded == body) return reply
        val segment = CitedAnswerVerifier.Segment(guarded, CitedAnswerVerifier.Status.PLAIN, emptyList(), null)
        val cited = reply.cited?.copy(segments = listOf(segment), answer = guarded)
        return reply.copy(
            message = reply.message.copy(content = guarded,
                verification = if (cited != null) VerificationCodec.encode(cited) else reply.message.verification),
            lines = reply.lines?.let { listOf(AnswerSourceFlow.Line(guarded, AnswerSourceFlow.Status.UNVERIFIED,
                type = "action")) },
            cited = cited)
    }
}
