package org.ecangi.agent.iaaa.screen

/**
 * A short order to operate the phone ("افتح إعدادات البطارية", "open the camera", "ouvre WhatsApp").
 * Such an order is answered on its own: the previous research in the conversation is not sent with it,
 * so the model acts on the phone instead of continuing the earlier report.
 */
object PhoneCommand {
    private const val MAX_WORDS = 14
    private val VERB = Regex("(?i)^\\s*(?:(?:إيجل|ايجل|إيغل|ايغل|eagle)\\s*[،,:]?\\s*)?(?:من فضلك\\s+|please\\s+|s'il te plaît\\s+)?" +
        "(?:افتح|إفتح|اذهب|إذهب|روح|ادخل|إدخل|اضغط|إضغط|شغّل|شغل|أغلق|اغلق|سكّر|سكر|ارجع|إرجع|انتقل|مرّر|مرر|اكتب في|" +
        "open|go to|go back|tap|press|launch|close|scroll|turn on|turn off|switch|" +
        "ouvre|va dans|va à|appuie|lance|ferme|reviens|active|désactive)(?:\\s|$)")

    fun isCommand(question: String): Boolean =
        question.trim().split(Regex("\\s+")).size <= MAX_WORDS && VERB.containsMatchIn(question)
}
