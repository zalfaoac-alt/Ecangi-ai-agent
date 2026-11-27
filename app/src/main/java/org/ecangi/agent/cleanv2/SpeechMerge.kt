package org.ecangi.agent.cleanv2

/**
 * When is he done talking? Android's recognizer cuts his sentence at every short pause, so Eagle decides itself:
 * nothing is sent while he is speaking (start of speech or words arriving), and after he stops it waits a little
 * longer when he stopped on a word that announces more ("و", "بس", "يعني", "and", "but", "et"…) or said one word,
 * and less after a clear question. Pieces are joined, an exact repeat of the last piece is dropped. Pure (tested).
 */
class SpeechMerge {
    companion object {
        const val SETTLE_MS = 1_300L
        private const val MORE_MS = 1_700L
        private const val QUESTION_MS = 900L
        private val CONTINUES = Regex("(?i)(?:^|\\s)(?:و|بس|يعني|إنو|انو|اللي|يلي|او|أو|لأن|لانو|لإنو|مع|في|على|عن|من|ل|إذا|اذا|بعدين|كمان|متل|" +
            "and|but|so|or|because|then|to|the|a|an|with|for|of|if|um|uh|like|et|mais|ou|donc|parce|que|de|le|la|les|avec|pour|euh|" +
            "w|bas|ya3ne|ya3ni|aw|eza|iza|ba3den|kamen)\\s*$")

        /** Pure: how long to wait after he stops, given what he has said so far. */
        fun waitFor(text: String): Long {
            val t = text.trim()
            return when {
                t.isEmpty() -> SETTLE_MS
                CONTINUES.containsMatchIn(t) -> SETTLE_MS + MORE_MS
                t.endsWith("?") || t.endsWith("؟") || t.endsWith("!") -> QUESTION_MS
                t.split(Regex("\\s+")).size == 1 -> SETTLE_MS + 700
                else -> SETTLE_MS
            }
        }
    }

    private val text = StringBuilder()
    private var lastPiece = ""; private var last = 0L
    private var talking = false
    private var stoppedAt = 0L
    val active get() = text.isNotEmpty()
    /** When he last stopped talking (for the measured endpoint delay). */
    val stoppedSince get() = maxOf(stoppedAt, last)

    fun add(piece: String, now: Long) {
        val p = piece.trim()
        if (p.isEmpty() || (p == lastPiece && now - last < 2_000)) return   // the same piece twice is one piece
        if (text.isNotEmpty()) text.append(' ')
        text.append(p); lastPiece = p; last = now; talking = false; stoppedAt = now
    }

    /** He started (or is still) talking: nothing is sent; he stopped: the wait starts now. */
    fun speaking(on: Boolean, now: Long) { if (on) { if (!talking) talkingSince = now; talking = true } else if (talking) { talking = false; stoppedAt = now } }
    private var talkingSince = 0L

    /** Milliseconds still to wait before his request is complete (0 = send now; null = nothing to send yet). */
    fun remaining(now: Long): Long? {
        // "Talking" with no word for 15 s (a cough, an engine that never says end of speech) no longer holds his request.
        if (talking && now - maxOf(talkingSince, last) > 15_000) { talking = false; stoppedAt = now - SETTLE_MS }
        if (text.isEmpty() || talking) return null
        return (waitFor(text.toString()) - (now - maxOf(stoppedAt, last))).coerceAtLeast(0)
    }

    /** The joined request once he has finished (or [force]: he tapped the microphone), else null. */
    fun take(now: Long, force: Boolean = false): String? {
        if (text.isEmpty() || (!force && remaining(now) != 0L)) return null
        return text.toString().also { clear() }
    }

    fun clear() { text.clear(); lastPiece = ""; talking = false }
}
