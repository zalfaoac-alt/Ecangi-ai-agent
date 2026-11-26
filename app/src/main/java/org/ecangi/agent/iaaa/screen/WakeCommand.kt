package org.ecangi.agent.iaaa.screen

/**
 * The floating microphone hears everything, but only speech that starts with Eagle's name is a command:
 * "إيجل، افتح الكاميرا … نفّذ". The command ends when the owner says "نفّذ" (or "execute"/"exécute"),
 * or taps the microphone; there is no time limit. Everything else (TV, people nearby) is ignored.
 */
class WakeCommand {
    companion object {
        private val WAKE = Regex("(?i)(?:إيجل|ايجل|إيغل|ايغل|إيقل|ايقل|اي جل|إي جل|eagle|igle)[\\s،,:.!؟?]*")
        private val END = Regex("(?i)(?:^|[\\s،,.!])(?:نفّذ|نفِّذ|نفذ|execute|exécute|go ahead)(?=$|[\\s،,.!])")
        private val TRIM = charArrayOf(' ', '،', ',', '.', ':', '!')
    }

    var collecting = false
        private set
    private val buffer = StringBuilder()

    /** Feeds one recognised piece of speech; returns the finished command when "نفّذ" was said. */
    fun hear(text: String): String? {
        var rest = text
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
        return null
    }

    /** The owner tapped the microphone: whatever was said after "إيجل" is the command. */
    fun finishNow(): String? = if (collecting) finish() else null

    fun reset() { collecting = false; buffer.clear() }

    private fun add(piece: String) {
        val p = piece.trim(*TRIM)
        if (p.isNotEmpty()) { if (buffer.isNotEmpty()) buffer.append(' '); buffer.append(p) }
    }

    private fun finish(): String? {
        val command = buffer.toString().trim(*TRIM)
        reset()
        return command.ifBlank { null }
    }
}
