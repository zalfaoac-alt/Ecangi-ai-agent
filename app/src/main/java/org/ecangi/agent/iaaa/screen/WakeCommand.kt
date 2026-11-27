package org.ecangi.agent.iaaa.screen

/**
 * The floating microphone hears everything, but only speech that starts with Eagle's name ("إيجل" or "نسر") is a command:
 * "إيجل، افتح الكاميرا … نفّذ". The command ends when the owner says "نفّذ" (or "execute"/"exécute"),
 * or taps the microphone; there is no time limit. Everything else (TV, people nearby) is ignored.
 */
class WakeCommand {
    companion object {
        /** The name must open the utterance ("شفت النسر…" on TV is not a command), as a whole word ("beagle" is not Eagle). */
        private val WAKE = Regex("(?i)^\\s*(?:يا\\s+)?(?:إيجل|ايجل|إيغل|ايغل|إيقل|ايقل|اي جل|إي جل|النسر|نسر|eagle|aigle)(?!\\p{L})[\\s،,:.!؟?]*")
        private val END = Regex("(?i)(?:^|[\\s،,.!])(?:نفّذ|نفِّذ|نفذ|execute|exécute)(?=$|[\\s،,.!])")
        /** After the name, a pause this long forgets what was collected: background talk cannot pile up into a command. */
        const val COLLECT_MS = 30_000L
        /** After Eagle answers, the owner keeps talking without the name for this long (a real conversation). */
        const val CONVERSE_MS = 60_000L
        private val CLOSE = Regex("(?i)^\\s*(?:(?:خلص|خلاص|خلصنا|شكرا|شكراً|يسلمو|يسلم تمك|بس هيك|that'?s all|thanks|thank you|merci|c'est tout)[\\s،,.!؟?]*)+$")
        private val TRIM = charArrayOf(' ', '،', ',', '.', ':', '!')
    }

    var collecting = false
        private set
    private var openUntil = 0L

    /** Eagle just answered: the next words are for it, no name needed, for [CONVERSE_MS]. */
    fun openConversation(now: Long = System.currentTimeMillis()) { openUntil = now + CONVERSE_MS }
    fun conversing(now: Long = System.currentTimeMillis()) = openUntil > 0 && now <= openUntil
    private val buffer = StringBuilder()
    private var lastHeard = 0L

    /**
     * Feeds one recognised utterance. "نسر، افتح الكاميرا" runs as soon as the owner pauses; saying only the name
     * makes the next utterance the command. "نفّذ" at the end is still understood and removed.
     */
    fun hear(text: String, now: Long = System.currentTimeMillis()): String? {
        if (collecting && now - lastHeard > COLLECT_MS) reset()
        lastHeard = now
        var rest = text
        if (!collecting && openUntil > 0) {
            if (now > openUntil) openUntil = 0
            else {
                if (CLOSE.containsMatchIn(rest)) { openUntil = 0; return null }  // "خلص" / "شكراً" ends the conversation
                WAKE.find(rest)?.let { rest = rest.substring(it.range.last + 1) }
                collecting = true
                buffer.clear()
            }
        }
        if (!collecting) {
            val wake = WAKE.find(rest) ?: return null
            rest = rest.substring(wake.range.last + 1)
            collecting = true
            buffer.clear()
        }
        val end = END.find(rest)
        if (end != null) {
            add(rest.substring(0, end.range.first))
            return finish()
        }
        add(rest)
        return if (buffer.isNotEmpty()) finish() else null
    }

    /** The owner tapped the microphone: whatever was said after "إيجل" is the command. */
    fun finishNow(): String? = if (collecting) finish() else null

    fun reset() { collecting = false; buffer.clear(); openUntil = 0 }

    private fun add(piece: String) {
        val p = piece.trim(*TRIM)
        if (p.isNotEmpty()) { if (buffer.isNotEmpty()) buffer.append(' '); buffer.append(p) }
    }

    private fun finish(): String? {
        val command = buffer.toString().trim(*TRIM)
        collecting = false; buffer.clear()
        return command.ifBlank { null }
    }
}
