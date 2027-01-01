package org.ecangi.agent.iaaa.phone

import java.util.concurrent.atomic.AtomicReference

/**
 * EAG-023: an alarm Eagle proposed and the owner has not yet approved. When the owner asks for an alarm without an
 * exact time ("نبهني بكرا الصبح"), the tool does not guess: it records ONE offer bound to the exact time and label and
 * to the owner message it answers, and Eagle asks. Only a plain yes in the owner's very next message approves it, and
 * the offer is consumed atomically before the clock intent is sent: a second yes finds nothing. A new explicit order
 * ("نبهني الساعة 7") never needs an offer. Nothing is persisted: a restart or 10 minutes drop the offer.
 */
object PendingAlarm {
    data class Offer(val time: Pair<Int, Int>, val label: String?, val askedAfter: String, val at: Long)

    const val TTL_MS = 10 * 60_000L
    private val current = AtomicReference<Offer?>(null)

    private val YES = Regex(
        "(?iu)^\\s*(?:(?:يا\\s+)?(?:إيجل|ايجل|نسر|eagle)[\\s،,]*)?" +
            "(?:نعم|اي|إي|ايه|إيه|أيوه|ايوه|ايوا|اكيد|أكيد|تمام|طيب|موافق|اوكي|أوكي|ok|okay|yes|yeah|yep|sure|oui|d'accord|ouais)" +
            "[\\s!.،,؟?]*$")

    /** Pure: a bare yes, nothing else (an added time, label or condition is a new order, not an approval). */
    fun isBareYes(text: String): Boolean = YES.matches(text.trim())

    private fun normalLabel(label: Any?): String? = (label as? String)?.trim()?.ifEmpty { null }

    fun offer(time: Pair<Int, Int>, label: Any?, askedAfter: String, now: Long = System.currentTimeMillis()): Offer =
        Offer(time, normalLabel(label), askedAfter, now).also { current.set(it) }

    private fun live(now: Long): Offer? = current.get()?.takeIf { now - it.at in 0..TTL_MS }

    /** Does this owner message answer the live offer with a bare yes? (no arguments checked, nothing consumed) */
    fun answers(owner: PhoneIntents.Owner?, now: Long = System.currentTimeMillis()): Boolean {
        val o = live(now) ?: return false
        return owner != null && isBareYes(owner.text) && owner.earlier == o.askedAfter
    }

    /** Is this exact alarm the one the yes approves? (nothing consumed) */
    fun matches(owner: PhoneIntents.Owner?, time: Pair<Int, Int>?, label: Any?, now: Long = System.currentTimeMillis()): Boolean {
        val o = live(now) ?: return false
        return answers(owner, now) && o.time == time && o.label == normalLabel(label)
    }

    /** Takes the offer once, only for the exact alarm it describes. */
    fun consume(owner: PhoneIntents.Owner?, time: Pair<Int, Int>?, label: Any?, now: Long = System.currentTimeMillis()): Boolean {
        val o = live(now) ?: return false
        return matches(owner, time, label, now) && current.compareAndSet(o, null)
    }

    fun clear() = current.set(null)
}
