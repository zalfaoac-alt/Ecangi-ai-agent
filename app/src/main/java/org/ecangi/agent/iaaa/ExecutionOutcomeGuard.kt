package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject

/**
 * One receipt-based action verdict for the core and the chat renderer.
 * Never classify success by inspecting the model's prose. When a consequential result failed,
 * is partial or is unconfirmed, replace the untrusted prose with the actual execution report.
 */
internal object ExecutionOutcomeGuard {
    data class Outcome(val record: ToolExecutionRecord, val status: Status, val reason: String,
                       val filename: String? = null, val saved: Boolean = false, val readBack: Boolean = false)

    fun assess(records: List<ToolExecutionRecord>): List<Outcome> = records
        .filter { ExecutionPolicy.consequential(it.name) }
        .map { r ->
            val verdict = StepVerifier.verify(r.name, r.success, r.output)
            val file = if (r.name == "save_to_file" && r.success)
                runCatching { JSONObject(r.output) }.getOrNull() else null
            val name = (file?.opt("filename") as? String)?.takeIf { n ->
                n.isNotBlank() && n.length <= 255 && n.none { it.isISOControl() || it == '/' || it == '\\' || it == '[' || it == ']' }
            }
            val saved = file?.opt("saved") == true && name != null &&
                ((file.opt("bytes") as? Number)?.toLong() ?: 0) > 0
            val readBack = saved && file?.opt("readBack") == true
            if (saved && !readBack && verdict.status == Status.FAILED)
                Outcome(r, Status.PARTIAL, "file saved; read-back not established", name, true, false)
            else Outcome(r, verdict.status, verdict.reason, name, saved, readBack)
        }

    // Reuse the existing owner-action gate for an explicit document request with no dispatch.
    // It establishes only that an action was requested, never that it succeeded.
    private fun missingDocument(records: List<ToolExecutionRecord>, question: String): Boolean =
        records.isEmpty() && PhoneIntents.ownerAsked("create_document", PhoneIntents.Owner(question))

    private fun report(records: List<ToolExecutionRecord>, question: String): String? {
        val outcomes = assess(records)
        val lang = ToolLimitEnding.languageOf(question)
        val missing = missingDocument(records, question)
        val blocked = outcomes.any { it.status in setOf(Status.FAILED, Status.PARTIAL, Status.UNCONFIRMED) }
        if (!missing && !blocked && outcomes.none { it.record.name == "save_to_file" }) return null
        fun localized(ar: String, fr: String, en: String) = when (lang) { "ar" -> ar; "fr" -> fr; else -> en }
        if (missing) return localized("حالة التنفيذ: لم يُنفَّذ أي إجراء.", "État de l’exécution : aucune action exécutée.", "Execution status: no action executed.")
        val header = when {
            outcomes.all { it.status == Status.FAILED } -> localized("حالة التنفيذ: فشل.", "État de l’exécution : échec.", "Execution status: failed.")
            blocked -> localized("حالة التنفيذ: غير مكتمل.", "État de l’exécution : incomplet.", "Execution status: incomplete.")
            else -> localized("حالة التنفيذ: نتائج الأدوات الفعلية.", "État de l’exécution : résultats réels des outils.", "Execution status: actual tool results.")
        }
        val lines = outcomes.map { o ->
            val name = o.filename?.let { " — $it" }.orEmpty()
            val detail = when {
                o.saved && o.readBack && o.filename?.endsWith(".pdf") == true ->
                    localized("حُفظ الملف وأعيد فتح بنيته؛ لم يُتحقق من مطابقة المحتوى.", "Fichier enregistré et structure rouverte ; conformité du contenu non vérifiée.", "File saved and structure reopened; content match not verified.")
                o.saved && o.readBack ->
                    localized("حُفظ الملف وثبتت قراءته بحسب الإيصال.", "Fichier enregistré et relu selon le reçu.", "File saved and read back according to the receipt.")
                o.saved -> localized("حُفظ الملف؛ لم يثبت التحقق من القراءة.", "Fichier enregistré ; relecture non établie.", "File saved; read-back not established.")
                o.status == Status.FAILED -> if (o.record.output == "APPROVAL_PREVIEW_TOO_LARGE")
                    localized("لم يُنفَّذ الإجراء: المعاينة الكاملة تتجاوز حدّ العرض الآمن. اطلب محتوى أقصر أو نطاقاً أضيق.", "Action non exécutée : l’aperçu complet dépasse la limite.", "Action not executed: the full preview is too large.")
                else localized("أبلغت الأداة عن فشل أو لم تُثبت النتيجة.", "L’outil a signalé un échec ou n’a pas établi le résultat.", "The tool reported failure or did not establish the result.")
                o.status == Status.PARTIAL -> localized("تنفيذ جزئي فقط.", "Exécution partielle uniquement.", "Partial execution only.")
                o.status == Status.UNCONFIRMED -> localized("النتيجة غير مؤكدة؛ تحقق قبل إعادة المحاولة.", "Résultat non confirmé ; vérifiez avant de réessayer.", "Outcome unconfirmed; check before retrying.")
                o.status == Status.VERIFIED -> localized("نتيجة مثبتة بإيصال الأداة.", "Résultat établi par le reçu de l’outil.", "Result established by the tool receipt.")
                else -> localized("نُفّذت الأداة دون إثبات مستقل للنتيجة.", "Outil exécuté sans preuve indépendante du résultat.", "Tool executed without independent proof of the result.")
            }
            "${o.record.name}$name: $detail"
        }
        return (listOf(header) + lines).joinToString("\n")
    }

    fun apply(answer: AgentAnswer, records: List<ToolExecutionRecord>, all: List<ToolExecutionRecord>,
              question: String, envelopeMode: Boolean): AgentAnswer {
        val body = report(records, question) ?: return answer
        val text = if (envelopeMode) JSONObject().put("mode", "chat").put("answer", body)
            .put("citations", JSONArray()).toString() else body
        return answer.copy(text = text, toolResults = all.toList())
    }

    /** Equality against the regenerated native report, not a prefix or a keyword in model text. */
    fun alreadyRendered(body: String, records: List<ToolExecutionRecord>, question: String): Boolean =
        report(records, question)?.let { it == body.trim() } == true
}
