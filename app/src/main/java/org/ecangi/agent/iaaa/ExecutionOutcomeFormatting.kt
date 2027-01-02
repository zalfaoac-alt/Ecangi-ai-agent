package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.documents.DocumentPreview
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.schedule.ScheduleReceipt

/** Text rendering only: no dispatch or change to the original receipt. */
internal object ExecutionOutcomeFormatting {
    /** Owner's rule (Dec 10 2026): short plain lines, no technical status block, no unchecked text after a failure. */
    fun clock(reminder: ScheduleReceipt.RecordedReminder): String {
        val t = reminder.time
        if ('T' !in t) return t
        val today = runCatching { java.time.LocalDate.now(java.time.ZoneId.of(reminder.zone)).toString() }.getOrNull()
        // The date is shown only when the reminder is not for today (owner's test, Dec 11 2026).
        return t.substringAfter('T').take(5) + if (t.substringBefore('T') == today) "" else " (" +
            t.substringBefore('T') + ")"
    }

    /**
     * Free exam WR2 (Jan 2 2027): he asked for a letter, the file was not saved, and the letter itself was lost with
     * it. What was to be written into the file is his work and is given to him, named as the text that was not saved.
     * Null = nothing lost.
     */
    fun unsaved(outcomes: List<ExecutionOutcomeGuard.Outcome>, l: (String, String, String) -> String): String? {
        fun text(r: ToolExecutionRecord) = StrictJson.objectOrNull(r.asked.orEmpty())?.let {
            when (r.name) { "save_to_file" -> it.optString("content"); "create_document" -> DocumentPreview.text(it)
                else -> "" } }?.trim().orEmpty()
        val kept = outcomes.filter { it.saved }.map { text(it.record) }
        val lost = outcomes.filter { !it.saved && it.status == StepVerifier.Status.FAILED }.map { text(it.record) }
            .filter { it.isNotEmpty() && it !in kept }.distinct()
        return if (lost.isEmpty()) null else l("هذا هو النص الذي لم يُحفظ في ملف:",
            "Voici le texte qui n’a pas été enregistré :",
            "This is the text that was not saved to a file:") + "\n\n" + lost.joinToString("\n\n---\n\n")
    }

    fun phoneLine(tool: String, seen: Boolean, target: String, l: (String, String, String) -> String): String = when (
        tool) {
        "compose_message" -> if (seen) l("ظهر التطبيق والرسالة جاهزة؛ الإرسال عليك، ولم يرسل إيجل شيئاً.",
            "L’application est ouverte avec le message prêt ; l’envoi vous revient, Eagle n’a rien envoyé.",
            "The app is open with the message ready; sending is up to you, Eagle sent nothing.")
            else l("طلبت فتح التطبيق لكنه لم يظهر على الشاشة؛ لم يُرسل شيء.",
            "Ouverture demandée mais l’application n’est pas apparue ; rien n’a été envoyé.",
            "Asked Android to open the app but it did not appear; nothing was sent.")
        "dial" -> if (seen) l("ظهرت شاشة الاتصال؛ لم يتصل إيجل بنفسه.",
            "Le composeur est ouvert ; Eagle n’a pas appelé.",
            "The dialer is open; Eagle did not place the call.")
            else l("طلبت فتح شاشة الاتصال لكنها لم تظهر؛ لم يتم أي اتصال.",
                "Composeur demandé mais non apparu ; aucun appel.",
            "Asked for the dialer but it did not appear; no call was placed.")
        "set_alarm" -> if (seen) l("ظهرت الساعة لضبط المنبّه على $target.",
            "L’horloge est ouverte pour l’alarme de $target.",
            "The clock opened to set the alarm for $target.")
            else l("طلبت ضبط المنبّه على $target لكن الساعة لم تظهر؛ تأكد منه.",
                "Alarme de $target demandée, horloge non apparue ; vérifiez.",
            "Asked for a $target alarm but the clock did not appear; please check.")
        "set_timer" -> if (seen) l("ظهرت الساعة لبدء مؤقت $target.",
            "L’horloge est ouverte pour un minuteur de $target.",
            "The clock opened to start a $target timer.")
            else l("طلبت مؤقت $target لكن الساعة لم تظهر؛ تأكد منه.",
                "Minuteur de $target demandé, horloge non apparue ; vérifiez.",
            "Asked for a $target timer but the clock did not appear; please check.")
        "add_calendar_event" -> if (seen) l("ظهر التقويم لإضافة الموعد؛ احفظه هناك.",
            "L’agenda est ouvert ; enregistrez l’événement.",
            "The calendar opened; save the event there.")
            else l("طلبت فتح التقويم لكنه لم يظهر.", "Agenda demandé mais non apparu.",
                "Asked for the calendar but it did not appear.")
        else -> if (seen) l("ظهر التطبيق على الشاشة.", "L’application est apparue.", "The app appeared on screen.")
            else l("طلبت فتح التطبيق لكنه لم يظهر على الشاشة.",
                "Ouverture demandée mais l’application n’est pas apparue.",
            "Asked Android to open the app but it did not appear.")
    }
}
