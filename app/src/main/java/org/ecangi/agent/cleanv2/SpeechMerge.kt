package org.ecangi.agent.cleanv2

/**
 * Android's recognizer cuts the owner's sentence at every short pause. Pieces that follow each other within
 * [SETTLE_MS] are joined into one request, so "افتحلي… الكاميرا" is one command, not two. Pure (tested).
 */
class SpeechMerge {
    companion object { const val SETTLE_MS = 1_800L }
    private val text = StringBuilder()
    private var last = 0L
    val active get() = text.isNotEmpty()

    fun add(piece: String, now: Long) {
        val p = piece.trim()
        if (p.isEmpty()) return
        if (text.isNotEmpty()) text.append(' ')
        text.append(p); last = now
    }

    /** The joined request once he has been quiet for [SETTLE_MS] (or [force]), else null. */
    fun take(now: Long, force: Boolean = false): String? {
        if (text.isEmpty() || (!force && now - last < SETTLE_MS)) return null
        return text.toString().also { text.clear() }
    }

    fun clear() = text.clear()
}
