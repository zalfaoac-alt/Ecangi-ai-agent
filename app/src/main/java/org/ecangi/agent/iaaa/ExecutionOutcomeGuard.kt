package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.governance.ApprovalPolicy

import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.documents.DocumentProof
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.live.LivePhase
import org.ecangi.agent.iaaa.live.LiveTool
import org.ecangi.agent.iaaa.live.LiveToolReceipts
import org.ecangi.agent.iaaa.schedule.ScheduleReceipt
import org.json.JSONArray
import org.json.JSONObject

/** Receipt-derived reporting, not authorization or analysis of natural-language claims. */
internal object ExecutionOutcomeGuard {
    data class Outcome(val record: ToolExecutionRecord, val status: Status, val reason: String,
                       val filename: String? = null, val saved: Boolean = false, val readBack: Boolean = false,
                       val contentVerified: Boolean = false)

    fun isAction(tool: String, permission: ToolPermission? = null): Boolean =
        when (ActionGate.categoryOf(tool)) {
            ActionGate.Category.READ, ActionGate.Category.PRIVATE_READ -> false
            ActionGate.Category.DEVICE_CONTROL -> tool != "screen_read"
            ActionGate.Category.DEVICE_REVERSIBLE, ActionGate.Category.EXTERNAL_COMM -> true
            null -> ExecutionPolicy.levelOf(tool)?.let { it != ExecutionPolicy.Level.READ }
                ?: (permission != null && permission != ToolPermission.READ_ONLY)
        }

    private fun file(record: ToolExecutionRecord): JSONObject? =
        if (record.success && record.name in setOf("save_to_file", "create_document"))
            runCatching { JSONObject(record.output) }.getOrNull() else null

    /** Computed once with the dispatched arguments when available; only the bounded verdict is retained. */
    fun verdict(record: ToolExecutionRecord, arguments: JSONObject? = null): StepVerifier.Verdict {
        val original = StepVerifier.verify(record.name, record.success, record.output, arguments)
        val j = file(record)
        val saved = j?.opt("saved") == true && j.opt("filename") is String &&
            ((j.opt("bytes") as? Number)?.toLong() ?: 0L) > 0L
        if (saved && j?.opt("readBack") == false && original.status == Status.FAILED)
            return StepVerifier.Verdict(Status.PARTIAL, "file saved; read-back not established")
        // Both the workspace and the chat must agree before a tracked write is marked VERIFIED.
        val live = LiveTool.fromKey(record.name)
        if (original.verified && arguments != null && live != null && live.writes) {
            val decision = LiveToolReceipts.classify(live, true, LiveToolReceipts.target(live, arguments),
                record.transportSuccess, record.output)
            if (decision.phase != LivePhase.VERIFIED)
                return StepVerifier.Verdict(Status.UNCONFIRMED, "requested result lacks matching workspace evidence")
        }
        return original
    }

    fun assess(records: List<ToolExecutionRecord>): List<Outcome> = records
        .filter { it.actionVerdict != null || isAction(it.name) }
        .map { r ->
            val v = r.actionVerdict ?: verdict(r)
            val j = file(r)
            val proof = if (r.name == "create_document") DocumentProof.parse(j) else null
            val name = (proof?.name ?: (j?.opt("filename") as? String))?.takeIf { n ->
                n.isNotBlank() && n.length <= 255 && n.none { it.isISOControl() || it == '/' || it == '\\' || it == '[' || it == ']' ||
                    Character.getType(it) == Character.FORMAT.toInt() }
            }
            val saved = name != null && j?.opt("saved") == true &&
                ((j.opt("bytes") as? Number)?.toLong() ?: 0) > 0
            val readBack = saved && j?.opt("readBack") == true
            Outcome(r, v.status, v.reason, name, saved, readBack,
                proof?.contentVerified == true || (r.name == "save_to_file" && v.verified))
        }

    private fun localized(lang: String, ar: String, fr: String, en: String) = when (lang) {
        "ar" -> ar; "fr" -> fr; else -> en
    }

    /** Display labels only; this table never grants permission or determines a verdict. */
    private val titles = mapOf(
        "save_to_file" to listOf("حفظ ملف", "Enregistrer un fichier", "Save file"),
        "create_document" to listOf("إنشاء مستند", "Créer un document", "Create document"),
        "remember" to listOf("حفظ في الذاكرة", "Mémoriser", "Save memory"),
        "forget" to listOf("نقل إلى سلة الذاكرة", "Mettre en corbeille mémoire", "Trash memory"),
        "compose_message" to listOf("تجهيز رسالة", "Préparer un message", "Prepare message"),
        "dial" to listOf("فتح الاتصال", "Ouvrir le composeur", "Open dialer"),
        "set_alarm" to listOf("ضبط منبه", "Régler une alarme", "Set alarm"),
        "set_timer" to listOf("ضبط مؤقت", "Régler un minuteur", "Set timer"),
        "remind_at" to listOf("تسجيل تذكير", "Créer un rappel", "Set reminder"),
        "schedule_daily" to listOf("جدولة مهمة يومية", "Planifier une tâche quotidienne", "Schedule daily task"),
        "cancel_schedule" to listOf("إلغاء جدولة", "Annuler la planification", "Cancel schedule"),
        "add_calendar_event" to listOf("إضافة موعد", "Ajouter un événement", "Add calendar event"),
        "navigate" to listOf("فتح الملاحة", "Ouvrir la navigation", "Open navigation"),
        "find_nearby" to listOf("فتح البحث القريب", "Ouvrir la recherche locale", "Open nearby search"),
        "open_app" to listOf("فتح تطبيق", "Ouvrir une application", "Open app"),
        "screen_tap" to listOf("لمس الشاشة", "Toucher l’écran", "Tap screen"),
        "screen_type" to listOf("إدخال نص", "Saisir du texte", "Type text"),
        "screen_scroll" to listOf("تمرير الشاشة", "Faire défiler", "Scroll screen"),
        "screen_back" to listOf("رجوع", "Retour", "Go back"),
        "screen_home" to listOf("فتح الشاشة الرئيسية", "Ouvrir l’accueil", "Open home"),
        "project_update" to listOf("تحديث مشروع", "Mettre à jour un projet", "Update project"),
        "photos_move" to listOf("نقل صور", "Déplacer des photos", "Move photos"),
        "photos_copy" to listOf("نسخ صور", "Copier des photos", "Copy photos"),
        "photos_edit" to listOf("تعديل صورة", "Modifier une photo", "Edit photo"),
        "photos_trash" to listOf("نقل صور إلى السلة", "Mettre des photos en corbeille", "Trash photos"),
        "photos_restore" to listOf("استعادة صور", "Restaurer des photos", "Restore photos"),
        "photos_share" to listOf("فتح مشاركة صور", "Ouvrir le partage de photos", "Open photo sharing"),
        "photos_describe" to listOf("تحليل صور", "Analyser des photos", "Analyze photos"),
        "task_start" to listOf("إنشاء مهمة", "Créer une tâche", "Create task"),
        "goal_plan" to listOf("إنشاء خطة", "Créer un plan", "Create plan")
    )

    private fun title(tool: String, lang: String): String = titles[tool]?.get(when (lang) {
        "ar" -> 0; "fr" -> 1; else -> 2
    }) ?: localized(lang, "إجراء آخر", "Autre action", "Other action")

    private fun before(lang: String) = localized(lang,
        "— ما كتبه إيجل قبل التحقق (نتيجة غير مؤكدة):",
        "— Texte écrit avant la vérification (résultat non confirmé) :",
        "— What Eagle wrote before the check (outcome not confirmed):")

    private data class Report(val text: String, val replace: Boolean)

    private fun report(records: List<ToolExecutionRecord>, all: List<ToolExecutionRecord>,
                       claims: List<String>?, lang: String, structured: Boolean): Report? {
        val outcomes = assess(records)
        val missing = claims.orEmpty().distinct().filter { id -> all.none { it.name == id } }
        val malformed = structured && claims == null && outcomes.isNotEmpty()
        if (outcomes.isEmpty() && missing.isEmpty()) return null
        val bad = outcomes.any { it.status == Status.FAILED || it.status == Status.PARTIAL }
        val uncertain = outcomes.any { it.status != Status.VERIFIED }
        // A recorded reminder has a native time to report, even when all action verdicts are VERIFIED.
        // An EXECUTED record without dispatched arguments may report local state, not intent or delivery proof.
        val reminders = outcomes.mapNotNull { o ->
            if (o.record.name != "remind_at" || !o.record.success ||
                o.status !in setOf(Status.VERIFIED, Status.EXECUTED)) null
            else ScheduleReceipt.recordedReminder(runCatching { JSONObject(o.record.output) }.getOrNull())
                ?.let { o.record.id to it }
        }.toMap()
        val nativeReminderReport = reminders.isNotEmpty() && missing.isEmpty() &&
            outcomes.all { it.status == Status.VERIFIED || it.record.id in reminders }
        // Keep Claude's rule: proven actions do not trigger a warning merely because claimed_actions is absent.
        if (!uncertain && missing.isEmpty() && reminders.isEmpty()) return null
        fun l(ar: String, fr: String, en: String) = localized(lang, ar, fr, en)
        val header = when {
            outcomes.isEmpty() -> l("حالة التنفيذ: لم يُنفَّذ أي إجراء.", "État de l’exécution : aucune action exécutée.", "Execution status: no action executed.")
            nativeReminderReport -> l("حالة التنفيذ: نتائج الأدوات الفعلية.", "État de l’exécution : résultats réels des outils.", "Execution status: actual tool results.")
            outcomes.all { it.record.output == ApprovalPolicy.DENIED_BY_OWNER } ->   // owner protocol: his refusal is not a failure
                l("حالة التنفيذ: رفضتَ، فلم يُنفَّذ شيء.", "État de l’exécution : vous avez refusé, rien n’a été fait.", "Execution status: you declined, so nothing was done.")
            outcomes.all { it.status == Status.FAILED } -> l("حالة التنفيذ: فشل.", "État de l’exécution : échec.", "Execution status: failed.")
            bad || missing.isNotEmpty() -> l("حالة التنفيذ: غير مكتمل.", "État de l’exécution : incomplet.", "Execution status: incomplete.")
            outcomes.any { it.status == Status.UNCONFIRMED } || (malformed && !uncertain) ->
                l("حالة التنفيذ: غير مؤكدة.", "État de l’exécution : non confirmé.", "Execution status: unconfirmed.")
            else -> l("حالة التنفيذ: نُفّذ دون إثبات.", "État de l’exécution : exécuté sans preuve.", "Execution status: executed without proof.")
        }
        val lines = outcomes.map { o ->
            val name = o.filename?.let { " — $it" }.orEmpty()
            val reminder = reminders[o.record.id]
            val phone = if (o.record.success && o.status in setOf(Status.EXECUTED, Status.UNCONFIRMED))
                org.ecangi.agent.iaaa.phone.PhoneLaunchReceipt.parse(o.record.name,
                    runCatching { JSONObject(o.record.output) }.getOrNull()) else null
            val detail = when {
                phone != null -> {
                    val launch = if (phone.foregroundConfirmed)
                        l("ظهر التطبيق على الشاشة", "L’application est apparue à l’écran", "The app appeared on screen")
                    else l("أُرسل طلب فتح التطبيق إلى Android؛ ظهور التطبيق غير مؤكد", "Ouverture demandée à Android ; apparition non confirmée", "Launch requested from Android; app visibility unconfirmed")
                    when (o.record.name) {
                        "compose_message" -> launch + if (phone.foregroundConfirmed)
                            l("؛ لم يثبت محتوى المسودة ولم يرسل إيجل الرسالة.", " ; contenu du brouillon non vérifié, aucun message envoyé par Eagle.", "; draft contents unverified, no message sent by Eagle.")
                        else l(" ولم يرسل إيجل الرسالة.", " ; aucun message envoyé par Eagle.", "; no message sent by Eagle.")
                        "set_alarm" -> launch + l("؛ الوقت المطلوب من الساعة: ${phone.target.removePrefix("alarm ")}؛ ضبط المنبه غير متحقق.",
                            " ; heure demandée : ${phone.target.removePrefix("alarm ")} ; alarme non vérifiée.",
                            "; requested clock time: ${phone.target.removePrefix("alarm ")}; alarm not verified.")
                        "set_timer" -> launch + l("؛ المدة المطلوبة: ${phone.target.removePrefix("timer ")}؛ بدء المؤقت غير متحقق.",
                            " ; durée demandée : ${phone.target.removePrefix("timer ")} ; démarrage non vérifié.",
                            "; requested duration: ${phone.target.removePrefix("timer ")}; timer start unverified.")
                        "open_app" -> launch + l("؛ لم يُتحقق من أي إجراء داخل التطبيق.", " ; aucune action interne vérifiée.", "; no action inside the app verified.")
                        "dial" -> launch + l("؛ لم يُجرِ إيجل اتصالاً.", " ; aucun appel passé par Eagle.", "; Eagle did not place a call.")
                        "add_calendar_event" -> launch + l("؛ حفظ الموعد غير متحقق.", " ; enregistrement non vérifié.", "; event saving unverified.")
                        else -> launch + l("؛ نتيجة البحث داخل التطبيق غير متحققة.", " ; résultat dans l’application non vérifié.", "; result inside the app unverified.")
                    }
                }
                o.record.name == "compose_message" && runCatching {
                    JSONObject(o.record.output).optJSONObject("error")?.optString("code") == "WHATSAPP_NOT_INSTALLED"
                }.getOrDefault(false) -> l("واتساب غير مثبت؛ لم يُفتح متصفح ولم يرسل إيجل رسالة.", "WhatsApp n’est pas installé ; aucun navigateur ouvert ni message envoyé.", "WhatsApp is not installed; no browser opened or message sent.")
                reminder != null -> {
                    val time = "${reminder.time} (${reminder.zone})"
                    val warning = runCatching { JSONObject(o.record.output).has("warning") }.getOrDefault(false)
                    l("سُجّل التذكير محلياً في $time؛ وصول الإشعار غير متحقق.",
                        "Rappel enregistré localement pour $time ; réception de la notification non vérifiée.",
                        "Reminder recorded locally for $time; notification delivery not verified.") +
                        if (warning) l(" تحقق من السماح بإشعارات التطبيق.", " Vérifiez les autorisations de notification.", " Check the app's notification permission.") else ""
                }
                o.saved && o.readBack && !o.contentVerified ->
                    l("حُفظ الملف وأعيد فتح بنيته؛ لم يُتحقق من مطابقة المحتوى.", "Fichier enregistré et structure rouverte ; conformité du contenu non vérifiée.", "File saved and structure reopened; content match not verified.")
                o.saved && o.readBack ->
                    l("حُفظ الملف وثبتت قراءته بحسب الإيصال.", "Fichier enregistré et relu selon le reçu.", "File saved and read back according to the receipt.")
                o.saved -> l("حُفظ الملف؛ لم يثبت التحقق من القراءة.", "Fichier enregistré ; relecture non établie.", "File saved; read-back not established.")
                o.record.output == ApprovalPolicy.DENIED_BY_OWNER -> l("رفضتَ هذا الإجراء.", "Vous avez refusé cette action.", "You declined this action.")
                o.status == Status.FAILED -> if (o.record.output == "APPROVAL_PREVIEW_TOO_LARGE")
                    l("لم يُنفَّذ الإجراء: المعاينة الكاملة تتجاوز حدّ العرض الآمن. اطلب محتوى أقصر أو نطاقاً أضيق.", "Action non exécutée : l’aperçu complet dépasse la limite.", "Action not executed: the full preview is too large.")
                else l("أبلغت الأداة عن فشل أو لم تُثبت النتيجة.", "L’outil a signalé un échec ou n’a pas établi le résultat.", "The tool reported failure or did not establish the result.")
                o.status == Status.PARTIAL -> l("تنفيذ جزئي فقط.", "Exécution partielle uniquement.", "Partial execution only.")
                o.status == Status.UNCONFIRMED -> l("النتيجة غير مؤكدة؛ تحقق قبل إعادة المحاولة.", "Résultat non confirmé ; vérifiez avant de réessayer.", "Outcome unconfirmed; check before retrying.")
                o.status == Status.VERIFIED -> l("نتيجة مثبتة بإيصال الأداة.", "Résultat établi par le reçu de l’outil.", "Result established by the tool receipt.")
                else -> l("نُفّذت الأداة دون إثبات مستقل للنتيجة.", "Outil exécuté sans preuve indépendante du résultat.", "Tool executed without independent proof of the result.")
            }
            title(o.record.name, lang) + name + ": " + detail
        }
        val notDispatched = missing.map { title(it, lang) + ": " +
            l("لم يُنفَّذ في هذا الدور.", "Non exécuté pendant ce tour.", "Not executed in this turn.") }
        val claimNotice = if (malformed && !nativeReminderReport) listOf(l("بيانات ادعاءات التنفيذ غير مكتملة أو غير صالحة.",
            "Les déclarations d’action sont absentes ou invalides.", "Action claims are missing or invalid.")) else emptyList()
        return Report((listOf(header) + lines + notDispatched + claimNotice).joinToString("\n"), bad || nativeReminderReport)
    }

    fun apply(answer: AgentAnswer, records: List<ToolExecutionRecord>, all: List<ToolExecutionRecord>,
              question: String, envelopeMode: Boolean): AgentAnswer {
        val lang = ToolLimitEnding.languageOf(question)
        val claims = if (envelopeMode) AnswerEnvelopeParser.actionClaims(answer.text) else null
        val report = report(records, all, claims, lang, envelopeMode) ?: return answer
        val original = if (envelopeMode) {
            (AnswerEnvelopeParser.parse(answer.text) as? AnswerEnvelopeParser.Parsed.Ok)?.envelope?.answer.orEmpty()
        } else answer.text
        val body = if (report.replace || original.isBlank()) report.text
            else report.text + "\n\n" + before(lang) + "\n" + original
        val text = if (envelopeMode) JSONObject().put("mode", "chat").put("answer", body)
            .put("citations", JSONArray()).put("claimed_actions", JSONArray()).toString() else body
        return answer.copy(text = text, toolResults = all.map { it.copy(actionReportRendered = true) })
    }

    /** Marker is set only by the native renderer, never parsed from model prose. */
    fun alreadyRendered(records: List<ToolExecutionRecord>): Boolean = records.any { it.actionReportRendered }
}
