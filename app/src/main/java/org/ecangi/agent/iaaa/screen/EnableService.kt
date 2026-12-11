package org.ecangi.agent.iaaa.screen

/**
 * The owner's Stop is lifted only by his own direct order: the long press on ▶, or the words «فعّل الخدمة»
 * (by voice Eagle first asks «بدك فعّل الخدمة؟» and waits for his yes, so a TV or another person cannot do it).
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
    private val YES = Regex("(?i)^\\s*(?:إيه|ايه|اي|إي|أي|نعم|أكيد|اكيد|إيه أكيد|طبعا|طبعاً|يلا|فعّلها|فعلها|yes|yeah|yep|sure|ok|okay|oui|d'accord)\\s*[.!؟?]*\\s*$")
    const val CONFIRM_MS = 60_000L
    /** The one pending question «بدك فعّل الخدمة؟»: where it was asked and when. A yes counts only for it. */
    private data class Pending(val channel: String, val at: Long, val id: Long)
    @Volatile private var pending: Pending? = null
    private val ids = java.util.concurrent.atomic.AtomicLong()

    /** Cancels the pending question (Stop pressed again, the conversation closed, the screen left). */
    fun cancelPending() { pending = null }

    const val ASK = "بدك فعّل الخدمة وإرجع إشتغل عالتلفون؟ قول «إيه» للتأكيد."
    const val DONE = "✅ تفعّلت الخدمة، فيّ إشتغل عالتلفون هلّق."
    private const val RESUME_FAILED = "تعذّر حفظ تفعيل الخدمة. الخدمة لا تزال متوقفة؛ حاول مجدداً."

    private fun ownerResume(): String {
        ScreenPolicy.resume(byOwner = true)
        return if (ScreenPolicy.stopped.get()) RESUME_FAILED else DONE
    }
    const val STOPPED_NOTE = "Eagle is stopped by the owner (Stop). Do not start new work until the owner resumes. " +
        "Tell him he can say «فعّل الخدمة» or long-press ▶."

    /** Pure: is this an order to enable? */
    fun isEnable(text: String) = ENABLE.find(text)?.let { END.matches(text.substring(it.range.last + 1)) } == true
    fun isYes(text: String) = YES.containsMatchIn(text)

    /**
     * Eagle's own reply when the owner's message is about lifting Stop, else null (the message goes to the model).
     * [voice] = spoken (floating microphone or voice conversation): then a yes is needed within a minute.
     */
    fun reply(text: String, voice: Boolean, now: Long = System.currentTimeMillis(), channel: String = if (voice) "voice" else "chat"): String? {
        if (!ScreenPolicy.stopped.get()) { pending = null; return if (isEnable(text)) "✅ الخدمة شغّالة أصلاً." else null }
        // The yes must answer THIS question: same conversation (channel), within a minute, nothing else said in between.
        val p = pending; pending = null
        if (voice && p != null && p.channel == channel && now - p.at in 0..CONFIRM_MS && isYes(text)) { return ownerResume() }
        if (!isEnable(text)) return null                   // anything else (another question, a yes elsewhere) cancels it
        if (voice) { pending = Pending(channel, now, ids.incrementAndGet()); return ASK }
        return ownerResume()                              // typed by him in the chat: his direct order
    }
}
