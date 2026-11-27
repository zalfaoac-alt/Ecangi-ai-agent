package org.ecangi.agent.iaaa.screen

/**
 * The owner's Stop is lifted only by his own direct order: the long press on ▶, or the words «فعّل الخدمة»
 * (by voice Eagle first asks «بدك فعّل الخدمة؟» and waits for his yes, so a TV or another person cannot do it).
 * A new question while stopped gets a normal answer; nothing on the phone runs until he enables it.
 */
object EnableService {
    private const val NAME = "(?:(?:يا\\s+)?(?:إيجل|ايجل|إيغل|ايغل|نسر|eagle)[\\s،,]*)?"
    /** The whole short message must be the order ("كيف بفعّل خدمة الرومينغ؟" is a question, not an order). */
    private val ENABLE = Regex("(?i)^\\s*$NAME(?:فع[ّ]?ل|شغ[ّ]?ل|رج[ّ]?ع)\\s+(?:ال)?(?:خدمة|خدمه)(?:\\s+(?:يا\\s+)?(?:إيجل|ايجل|نسر))?|" +
        "^\\s*$NAME(?:ارجع|إرجع|رجاع)\\s+(?:اشتغل|إشتغل)(?:\\s+(?:عالتلفون|على التلفون|عالهاتف|على الهاتف))?|" +
        "^\\s*$NAME(?:اسمحلك|بسمحلك|أسمح لك|اسمح لك)(?:\\s+(?:تشتغل|تعمل))?(?:\\s+(?:عالتلفون|على التلفون|على الهاتف))?|" +
        "^\\s*$NAME(?:enable|resume|turn on)\\s+(?:the\\s+)?(?:service|eagle|phone control)|^\\s*$NAME(?:active|réactive|reprends)\\s+(?:le\\s+)?(?:service|eagle)")
    private val END = Regex("^[\\s.!؟?،,]*$")
    private val YES = Regex("(?i)^\\s*(?:إيه|ايه|اي|إي|أي|نعم|أكيد|اكيد|إيه أكيد|طبعا|طبعاً|يلا|فعّلها|فعلها|yes|yeah|yep|sure|ok|okay|oui|d'accord)\\s*[.!؟?]*\\s*$")
    const val CONFIRM_MS = 60_000L
    @Volatile private var askedAt = 0L

    const val ASK = "بدك فعّل الخدمة وإرجع إشتغل عالتلفون؟ قول «إيه» للتأكيد."
    const val DONE = "✅ تفعّلت الخدمة، فيّ إشتغل عالتلفون هلّق."
    const val STOPPED_NOTE = "Eagle is stopped by the owner (Stop): it must not act on the phone. Answer what you can " +
        "without the phone, and tell him in his language that to let you act he can say «فعّل الخدمة» or long-press ▶."

    /** Pure: is this an order to enable? */
    fun isEnable(text: String) = ENABLE.find(text)?.let { END.matches(text.substring(it.range.last + 1)) } == true
    fun isYes(text: String) = YES.containsMatchIn(text)

    /**
     * Eagle's own reply when the owner's message is about lifting Stop, else null (the message goes to the model).
     * [voice] = spoken (floating microphone or voice conversation): then a yes is needed within a minute.
     */
    fun reply(text: String, voice: Boolean, now: Long = System.currentTimeMillis()): String? {
        if (!ScreenPolicy.stopped.get()) { askedAt = 0; return if (isEnable(text)) "✅ الخدمة شغّالة أصلاً." else null }
        if (voice && askedAt > 0 && now - askedAt <= CONFIRM_MS && isYes(text)) { askedAt = 0; ScreenPolicy.resume(byOwner = true); return DONE }
        if (!isEnable(text)) return null
        if (voice) { askedAt = now; return ASK }
        ScreenPolicy.resume(byOwner = true)
        return DONE
    }
}
