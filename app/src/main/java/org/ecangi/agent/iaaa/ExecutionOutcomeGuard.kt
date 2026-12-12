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
        if (tool == "composio_execute") true else when (ActionGate.categoryOf(tool)) {
            ActionGate.Category.READ, ActionGate.Category.PRIVATE_READ, ActionGate.Category.OWNER_CONNECTOR -> false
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

    /** File names this turn really saved (receipt says saved, with bytes): the chat shows each as a card. */
    fun savedFiles(records: List<ToolExecutionRecord>): List<String> =
        assess(records).filter { it.saved }.mapNotNull { it.filename }.distinct()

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
        "goal_plan" to listOf("إنشاء خطة", "Créer un plan", "Create plan"),
        "gmail_list" to listOf("قراءة رسائل Gmail", "Lire les e-mails Gmail", "Read Gmail messages"),
        "gmail_open" to listOf("فتح رسالة Gmail", "Ouvrir un e-mail Gmail", "Open Gmail message")
    )

    private fun title(tool: String, lang: String): String = titles[tool]?.get(when (lang) {
        "ar" -> 0; "fr" -> 1; else -> 2
    }) ?: localized(lang, "إجراء آخر", "Autre action", "Other action")

    private data class Report(val text: String, val replace: Boolean)

    /** Owner's rule (Dec 10 2026): short plain lines, no technical status block, no unchecked text after a failure. */
    private fun clock(reminder: ScheduleReceipt.RecordedReminder): String {
        val t = reminder.time
        if ('T' !in t) return t
        val today = runCatching { java.time.LocalDate.now(java.time.ZoneId.of(reminder.zone)).toString() }.getOrNull()
        // The date is shown only when the reminder is not for today (owner's test, Dec 11 2026).
        return t.substringAfter('T').take(5) + if (t.substringBefore('T') == today) "" else " (" + t.substringBefore('T') + ")"
    }

    private fun phoneLine(tool: String, seen: Boolean, target: String, l: (String, String, String) -> String): String = when (tool) {
        "compose_message" -> if (seen) l("ظهر التطبيق والرسالة جاهزة؛ الإرسال عليك، ولم يرسل إيجل شيئاً.",
            "L’application est ouverte avec le message prêt ; l’envoi vous revient, Eagle n’a rien envoyé.",
            "The app is open with the message ready; sending is up to you, Eagle sent nothing.")
            else l("طلبت فتح التطبيق لكنه لم يظهر على الشاشة؛ لم يُرسل شيء.",
            "Ouverture demandée mais l’application n’est pas apparue ; rien n’a été envoyé.",
            "Asked Android to open the app but it did not appear; nothing was sent.")
        "dial" -> if (seen) l("ظهرت شاشة الاتصال؛ لم يتصل إيجل بنفسه.", "Le composeur est ouvert ; Eagle n’a pas appelé.",
            "The dialer is open; Eagle did not place the call.")
            else l("طلبت فتح شاشة الاتصال لكنها لم تظهر؛ لم يتم أي اتصال.", "Composeur demandé mais non apparu ; aucun appel.",
            "Asked for the dialer but it did not appear; no call was placed.")
        "set_alarm" -> if (seen) l("ظهرت الساعة لضبط المنبّه على $target.", "L’horloge est ouverte pour l’alarme de $target.",
            "The clock opened to set the alarm for $target.")
            else l("طلبت ضبط المنبّه على $target لكن الساعة لم تظهر؛ تأكد منه.", "Alarme de $target demandée, horloge non apparue ; vérifiez.",
            "Asked for a $target alarm but the clock did not appear; please check.")
        "set_timer" -> if (seen) l("ظهرت الساعة لبدء مؤقت $target.", "L’horloge est ouverte pour un minuteur de $target.",
            "The clock opened to start a $target timer.")
            else l("طلبت مؤقت $target لكن الساعة لم تظهر؛ تأكد منه.", "Minuteur de $target demandé, horloge non apparue ; vérifiez.",
            "Asked for a $target timer but the clock did not appear; please check.")
        "add_calendar_event" -> if (seen) l("ظهر التقويم لإضافة الموعد؛ احفظه هناك.", "L’agenda est ouvert ; enregistrez l’événement.",
            "The calendar opened; save the event there.")
            else l("طلبت فتح التقويم لكنه لم يظهر.", "Agenda demandé mais non apparu.", "Asked for the calendar but it did not appear.")
        else -> if (seen) l("ظهر التطبيق على الشاشة.", "L’application est apparue.", "The app appeared on screen.")
            else l("طلبت فتح التطبيق لكنه لم يظهر على الشاشة.", "Ouverture demandée mais l’application n’est pas apparue.",
            "Asked Android to open the app but it did not appear.")
    }

    private fun report(records: List<ToolExecutionRecord>, all: List<ToolExecutionRecord>,
                       claims: List<String>?, lang: String): Report? {
        val outcomes = assess(records)
        val missing = claims.orEmpty().distinct().filter { id -> all.none { it.name == id } }
        if (outcomes.isEmpty() && missing.isEmpty()) return null
        val bad = outcomes.any { it.status == Status.FAILED || it.status == Status.PARTIAL }
        val uncertain = outcomes.any { it.status != Status.VERIFIED }
        // A recorded reminder has a native time to report, even when all action verdicts are VERIFIED.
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
        fun launch(o: Outcome) = if (o.record.success && o.status in setOf(Status.EXECUTED, Status.UNCONFIRMED))
            org.ecangi.agent.iaaa.phone.PhoneLaunchReceipt.parse(o.record.name, runCatching { JSONObject(o.record.output) }.getOrNull()) else null
        // A failure, an action claimed but never run, or nothing run at all: the model's text is not shown.
        val failedish = bad || missing.isNotEmpty() || outcomes.isEmpty()
        // A phone hand-off or an unconfirmed result: the native line says exactly what happened, the model's wording is not kept.
        val replace = failedish || nativeReminderReport || outcomes.any {
            (it.record.name == "composio_execute" && !readWithData(it)) || it.status == Status.UNCONFIRMED || launch(it) != null
        }
        val declined = outcomes.isNotEmpty() && outcomes.all { it.record.output == ApprovalPolicy.DENIED_BY_OWNER }
        val header = when {
            !failedish -> null
            outcomes.isEmpty() -> l("⚠️ لم يُنفَّذ شيء مما طُلب.", "⚠️ Rien de ce qui était demandé n’a été fait.", "⚠️ Nothing that was asked was done.")
            declined -> l("✋ رفضتَ، فلم يُنفَّذ شيء.", "✋ Vous avez refusé, rien n’a été fait.", "✋ You declined, so nothing was done.")
            outcomes.all { it.status == Status.FAILED } -> l("⚠️ فشل التنفيذ.", "⚠️ L’exécution a échoué.", "⚠️ Execution failed.")
            else -> l("⚠️ لم يكتمل التنفيذ.", "⚠️ Exécution incomplète.", "⚠️ Execution incomplete.")
        }
        val lines = outcomes.mapNotNull { o ->
            val name = o.filename?.let { " «$it»" }.orEmpty()
            val reminder = reminders[o.record.id]
            val phone = launch(o)
            val detail = when {
                o.record.name == "composio_execute" -> {
                    val receipt = runCatching { JSONObject(o.record.output) }.getOrNull()
                    val app = receipt?.optString("toolkit")?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,120}")) } ?: "Composio"
                    val slug = receipt?.optString("slug")?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,120}")) }.orEmpty()
                    val charge = receipt?.optJSONObject("instant_charge")
                    val priced = charge?.optString("amount")?.takeIf { it.isNotBlank() }?.let { amount -> "$amount ${charge.optString("currency")}" }
                    val cost = if (charge == null) "" else if (priced == null) l(" أُبلغ عن رسوم دون مبلغ مؤكد.",
                        " Des frais ont été signalés, sans montant confirmé.", " A charge was reported without a confirmed amount.")
                    else l(" الرسوم المبلَّغ عنها: $priced.", " Frais déclarés : $priced.", " Reported charge: $priced.")
                    val code = receipt?.optJSONObject("error")?.optString("code")
                    val result = when (o.status) {
                        Status.EXECUTED -> l("أبلغ التطبيق عن اكتمال الإجراء.", "L’application signale l’exécution.", "The app reported completion.")
                        Status.UNCONFIRMED -> l("النتيجة غير محسومة. لا تُعِد الإجراء قبل التحقق.",
                            "Résultat incertain. Vérifiez avant de réessayer.", "Outcome unknown. Check before retrying.")
                        else -> l("لم يؤكد التطبيق اكتمال الإجراء.", "L’application n’a pas confirmé l’exécution.", "The app did not report completion.")
                    }
                    if (receipt?.opt("read_only") == true && o.status == Status.EXECUTED) {
                        val source = if (app.equals("gmail", ignoreCase = true)) "Gmail" else app
                        val note = when {
                            receipt.optJSONObject("data") != null -> ""
                            receipt.opt("data_omitted") == true ->
                                l("\nالنتيجة أكبر من حدّ العرض. اطلب عدداً أقل من العناصر.",
                                    "\nLe résultat dépasse la limite d’affichage. Demandez moins d’éléments.",
                                    "\nThe result exceeds the display limit. Ask for fewer items.")
                            else -> l("\nلم يُرجع التطبيق بيانات للعرض.", "\nL’application n’a renvoyé aucune donnée à afficher.",
                                "\nThe app returned no data to display.")
                        }
                        l("من $source", "Depuis $source", "From $source") + cost + note
                    } else "$app ${slug.ifBlank { code.orEmpty() }}: $result$cost"
                }

                phone != null -> phoneLine(o.record.name, phone.foregroundConfirmed, phone.target.substringAfter(' '), ::l)
                o.record.name == "compose_message" && runCatching {
                    JSONObject(o.record.output).optJSONObject("error")?.optString("code") == "WHATSAPP_NOT_INSTALLED"
                }.getOrDefault(false) -> l("واتساب غير مثبت؛ لم يُرسل شيء.", "WhatsApp n’est pas installé ; rien n’a été envoyé.", "WhatsApp is not installed; nothing was sent.")
                reminder != null -> {
                    val warning = runCatching { JSONObject(o.record.output).has("warning") }.getOrDefault(false)
                    l("⏰ سجّلت التذكير الساعة ${clock(reminder)}.", "⏰ Rappel enregistré pour ${clock(reminder)}.",
                        "⏰ Reminder set for ${clock(reminder)}.") +
                        if (warning) l(" اسمح لإيجل بالإشعارات ليصلك.", " Autorisez les notifications d’Eagle.", " Allow Eagle's notifications so it reaches you.") else ""
                }
                o.saved && o.readBack && !o.contentVerified ->
                    l("حُفظ$name وأُعيد فتحه؛ لم أطابق محتواه.", "Enregistré$name et rouvert ; contenu non comparé.", "Saved$name and reopened; content not compared.")
                o.saved && o.readBack -> l("حُفظ$name وتأكدت من قراءته.", "Enregistré$name et relu.", "Saved$name and read back.")
                o.saved -> l("حُفظ$name لكن لم أتمكن من إعادة فتحه.", "Enregistré$name mais non relu.", "Saved$name but could not reopen it.")
                o.record.output == ApprovalPolicy.DENIED_BY_OWNER -> l("رفضتَ هذا الإجراء.", "Vous avez refusé cette action.", "You declined this action.")
                o.status == Status.FAILED -> if (o.record.output == "APPROVAL_PREVIEW_TOO_LARGE")
                    l("لم يُنفَّذ: المحتوى أطول من أن يُعرض عليك كاملاً. اطلب محتوى أقصر.", "Non exécuté : le contenu est trop long pour vous être montré. Demandez plus court.",
                        "Not done: the content is too long to show you in full. Ask for something shorter.")
                else l("فشل ولم يُنفَّذ.", "Échec, rien n’a été fait.", "Failed; nothing was done.")
                o.status == Status.PARTIAL -> l("نُفّذ جزئياً فقط.", "Fait en partie seulement.", "Only partly done.")
                o.status == Status.UNCONFIRMED -> l("لم أتأكد من النتيجة؛ تحقّق قبل إعادة المحاولة.", "Résultat non confirmé ; vérifiez avant de réessayer.",
                    "I could not confirm the result; check before retrying.")
                !failedish -> null   // ran or proven: nothing the owner needs to read
                o.status == Status.VERIFIED -> l("تمّ.", "Fait.", "Done.")
                else -> l("نُفّذ.", "Exécuté.", "Ran.")
            } ?: return@mapNotNull null
            if (reminder != null || o.record.name == "composio_execute") detail else title(o.record.name, lang) + ": " + detail
        }
        val notDispatched = missing.map { tool ->
            when {
                lang == "ar" && tool == "composio_execute" ->
                    "لم يُنفَّذ إجراء كومبوزيو، إذ لا يوجد له سجلّ تنفيذ في هذه المحاولة."
                lang == "ar" && tool !in titles ->
                    "لا أستطيع تسمية الإجراء غير المنفّذ، إذ لا يوجد له سجلّ تنفيذ في هذه المحاولة."
                else -> title(tool, lang) + ": " + l("لم يُنفَّذ.", "Non exécuté.", "Not done.")
            }
        }.distinct()
        // When there is no matching receipt, report only what the execution log can establish.
        if (lang == "ar" && outcomes.isEmpty() && missing.none { it in titles })
            return Report(notDispatched.joinToString("\n") { "⚠️ $it" }, replace = true)
        val retry = if (failedish && !declined && outcomes.none { it.record.name == "composio_execute" })
            listOf(l("اطلبه مرة أخرى إن أردت.", "Redemandez-le si vous voulez.", "Ask again if you want it.")) else emptyList()
        val shown = listOfNotNull(header) + lines + notDispatched + retry
        if (shown.isEmpty()) return null
        return Report(shown.joinToString("\n"), replace)
    }

    /** A completed Gmail read that returned data: the model's summary of it is the answer (live exam, Dec 11 2026: it was
     *  dropped). Other apps keep their native display of the data itself. */
    private fun readWithData(o: Outcome): Boolean = o.status == Status.EXECUTED &&
        runCatching { JSONObject(o.record.output) }.getOrNull()?.let {
            it.opt("read_only") == true && it.opt("toolkit") == "gmail" && it.optJSONObject("data") != null } == true

    fun apply(answer: AgentAnswer, records: List<ToolExecutionRecord>, all: List<ToolExecutionRecord>,
              question: String, envelopeMode: Boolean): AgentAnswer {
        val lang = ToolLimitEnding.languageOf(question)
        val claims = if (envelopeMode) AnswerEnvelopeParser.actionClaims(answer.text) else null
        val report = report(records, all, claims, lang) ?: return answer
        val original = if (envelopeMode) {
            (AnswerEnvelopeParser.parse(answer.text) as? AnswerEnvelopeParser.Parsed.Ok)?.envelope?.answer.orEmpty()
        } else answer.text
        val body = if (report.replace || original.isBlank()) report.text else report.text + "\n\n" + original
        val text = if (envelopeMode) JSONObject().put("mode", "chat").put("answer", body)
            .put("citations", JSONArray()).put("claimed_actions", JSONArray()).toString() else body
        return answer.copy(text = text, toolResults = all.map { it.copy(actionReportRendered = true) })
    }

    /** Marker is set only by the native renderer, never parsed from model prose. */
    fun alreadyRendered(records: List<ToolExecutionRecord>): Boolean = records.any { it.actionReportRendered }
}
