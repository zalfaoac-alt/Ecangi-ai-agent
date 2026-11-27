package org.ecangi.agent.iaaa.screen

/**
 * A short order to operate the phone ("افتح إعدادات البطارية", "open the camera", "ouvre WhatsApp").
 * Such an order is answered on its own: the previous research in the conversation is not sent with it,
 * so the model acts on the phone instead of continuing the earlier report.
 */
object PhoneCommand {
    private const val MAX_WORDS = 14
    private val VERB = Regex("(?i)^\\s*(?:(?:يا\\s+)?(?:إيجل|ايجل|إيغل|ايغل|النسر|نسر|eagle|aigle)\\s*[،,:]?\\s*)?(?:من فضلك\\s+|please\\s+|s'il te plaît\\s+)?" +
        // Arabic orders in any form: masculine, feminine (ادخلي), plural (افتحوا), "for me" (افتحلي، خذني).
        "(?:(?:افتح|إفتح|اذهب|إذهب|روح|ادخل|إدخل|فوت|اضغط|إضغط|كبس|شغّل|شغل|أغلق|اغلق|سكّر|سكر|طفّي|طفي|ارجع|إرجع|" +
        "انتقل|مرّر|مرر|اعرض|إعرض|ورّي|وري|فرجي|خذ|خد|شوف)(?:ي|وا|و|ني|لي|يلي|ينا|نا)?|اكتب في|" +
        "open|go to|go back|tap|press|launch|close|scroll|turn on|turn off|switch|show me|take me|" +
        "ouvre|ouvrez|va dans|va à|allez|appuie|lance|ferme|reviens|active|désactive|montre)(?:\\s|$)")

    fun isCommand(question: String): Boolean =
        question.trim().split(Regex("\\s+")).size <= MAX_WORDS && VERB.containsMatchIn(question)
}
