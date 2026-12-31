package org.ecangi.agent.cleanv2.dock

import org.ecangi.agent.cleanv2.PendingToolApproval
import org.ecangi.agent.cleanv2.components.ApprovalText
import org.ecangi.agent.cleanv2.components.approvalTitleIn

/** Texts and pure helpers of the bottom panel; every string follows the owner's chosen app language. */
object EagleDockText {
    enum class Key { HINT, WORKING, STOPPED, APPROVE, DENY, FULL_SCREEN, SERVICE_OFF, CLOSE_DESC, SEND_DESC, STOP_DESC }

    private val ar = mapOf(
        Key.HINT to "اكتب لإيجل…",
        Key.WORKING to "إيجل يعمل…",
        Key.STOPPED to "تم إيقاف الطلب.",
        Key.APPROVE to "موافق",
        Key.DENY to "رفض",
        Key.FULL_SCREEN to "هذا الإجراء يحتاج شاشة التأكيد الكاملة. اطلبه من داخل تطبيق إيجل.",
        Key.SERVICE_OFF to "خدمة التحكم بالشاشة متوقفة. فعّلها من إعدادات إمكانية الوصول.",
        Key.CLOSE_DESC to "إغلاق",
        Key.SEND_DESC to "أرسل السؤال", Key.STOP_DESC to "أوقف إيجل"
    )
    private val en = mapOf(
        Key.HINT to "Write to Eagle…",
        Key.WORKING to "Eagle is working…",
        Key.STOPPED to "The request was stopped.",
        Key.APPROVE to "Approve",
        Key.DENY to "Deny",
        Key.FULL_SCREEN to "This action needs the full confirmation screen. Ask for it inside the Eagle app.",
        Key.SERVICE_OFF to "Screen control is off. Turn it on in Accessibility settings.",
        Key.CLOSE_DESC to "Close",
        Key.SEND_DESC to "Send the question", Key.STOP_DESC to "Stop Eagle"
    )
    private val fr = mapOf(
        Key.HINT to "Écrire à Eagle…",
        Key.WORKING to "Eagle travaille…",
        Key.STOPPED to "La demande a été arrêtée.",
        Key.APPROVE to "Approuver",
        Key.DENY to "Refuser",
        Key.FULL_SCREEN to "Cette action exige l'écran de confirmation complet. Demandez-la dans l'application Eagle.",
        Key.SERVICE_OFF to "Le contrôle de l'écran est désactivé. Activez-le dans les réglages d'accessibilité.",
        Key.CLOSE_DESC to "Fermer",
        Key.SEND_DESC to "Envoyer la question", Key.STOP_DESC to "Arrêter Eagle"
    )

    fun text(key: Key, lang: String): String = (when (lang) { "ar" -> ar; "fr" -> fr; else -> en })[key].orEmpty()

    /** The panel shows plain text: Markdown marks are removed, line breaks stay. */
    fun plain(markdown: String): String = markdown.lines().joinToString("\n") { line ->
        line.trim().replace(Regex("^#+\\s*"), "").replace("**", "").replace("__", "").replace("`", "")
            .replace(Regex("^[*-]\\s+"), "• ")
    }.replace(Regex("\n{3,}"), "\n\n").trim()

    /**
     * One short approval question: what Eagle wants to do, in his language. Null when it does not fit the panel whole: he
     * never approves what he was not shown, so that is asked in the full app.
     */
    fun approvalLine(request: PendingToolApproval, lang: String): String? {
        val arabic = lang == "ar"
        val body = ApprovalText.of(request, arabic).whole
        return if (body.length > PREVIEW_CHARS) null else approvalTitleIn(request.tool, arabic) + "\n" + body
    }

    private const val PREVIEW_CHARS = 400
}
