package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.cleanv2.tr

/**
 * The owner's Stop is lifted only by his own direct order: the long press on ▶, or the words «فعّل الخدمة» typed by him in the chat.
 * A persisted Stop prevents new work until the owner enables the service.
 */
object EnableService {
    private const val NAME = "(?:(?:يا\\s+)?(?:إيجل|ايجل|إيغل|ايغل|نسر|eagle)[\\s،,]*)?"
    /** The whole short message must be the order ("كيف بفعّل خدمة الرومينغ؟" is a question, not an order). */
    private val ENABLE = Regex("(?i)^\\s*$NAME(?:فع[ّ]?ل|شغ[ّ]?ل|رج[ّ]?ع)\\s+(?:ال)?(?:خدمة|خدمه)(?:\\s+(?:يا\\s+)?(?:إيجل|ايجل|نسر))?|" +
        "^\\s*$NAME(?:ارجع|إرجع|رجاع)\\s+(?:اشتغل|إشتغل)(?:\\s+(?:عالتلفون|على التلفون|عالهاتف|على الهاتف))?|" +
        "^\\s*$NAME(?:اسمحلك|بسمحلك|أسمح لك|اسمح لك)(?:\\s+(?:تشتغل|تعمل))?(?:\\s+(?:عالتلفون|على التلفون|على الهاتف))?|" +
        "^\\s*$NAME(?:enable|resume|turn on)\\s+(?:the\\s+)?(?:service|eagle|phone control)|^\\s*$NAME(?:active|réactive|reprends)\\s+(?:le\\s+)?(?:service|eagle)")
    private val END = Regex("^[\\s.!؟?،,]*$")
    val DONE: String get() = tr("✅ تفعّلت الخدمة، فيّ إشتغل عالتلفون هلّق.")
    private val RESUME_FAILED: String get() = tr("تعذّر حفظ تفعيل الخدمة. الخدمة لا تزال متوقفة؛ حاول مجدداً.")

    private fun ownerResume(): String {
        ScreenPolicy.resume(byOwner = true)
        return if (ScreenPolicy.stopped.get()) RESUME_FAILED else DONE
    }
    const val STOPPED_NOTE = "Eagle is stopped by the owner (Stop). Do not start new work until the owner resumes. " +
        "Tell him he can say «فعّل الخدمة» or long-press ▶."

    /** Pure: is this an order to enable? */
    fun isEnable(text: String) = ENABLE.find(text)?.let { END.matches(text.substring(it.range.last + 1)) } == true

    /** Eagle's own reply when the owner's typed message is about lifting Stop, else null (the message goes to the model). */
    fun reply(text: String): String? {
        if (!ScreenPolicy.stopped.get()) return if (isEnable(text)) tr("✅ الخدمة شغّالة أصلاً.") else null
        return if (isEnable(text)) ownerResume() else null
    }
}
