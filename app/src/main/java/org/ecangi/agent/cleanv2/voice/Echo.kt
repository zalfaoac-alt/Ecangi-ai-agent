package org.ecangi.agent.cleanv2.voice

/**
 * Pure: his words apart from Eagle's own voice. While Eagle reads aloud, the microphone also hears the reading from the
 * loudspeaker. What is being read is known, so heard words that are in it are the echo and the others are his. The
 * recognizer writes an echo a little wrong, so a nearly equal word counts as the echo too.
 */
internal object Echo {
    /** His own words in [heard], from the first one that is not in [reading]; empty when it is all echo. */
    fun own(heard: String, reading: String): String {
        val words = heard.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val read = SpokenAnswer.words(reading).toSet()
        val first = words.indexOfFirst { !isEcho(it, read) }
        return if (first < 0) "" else words.drop(first).joinToString(" ")
    }

    /**
     * Does he want to speak? Two words of his own that are most of what follows, or one word that asks for silence.
     * One strange word alone is more often a misheard echo or a noise in the room.
     */
    fun interrupts(heard: String, reading: String): Boolean {
        val read = SpokenAnswer.words(reading).toSet()
        val mine = SpokenAnswer.words(own(heard, reading))
        val fresh = mine.count { !isEcho(it, read) }
        return fresh >= ENOUGH && fresh * 2 >= mine.size || mine.any { it in SpokenAnswer.SILENCE && it !in read }
    }

    private fun isEcho(word: String, read: Set<String>): Boolean = SpokenAnswer.words(word).all { one ->
        one in read || one.length >= LONG && read.any { near(one, it) }
    }

    /** At most one letter in three differs. */
    private fun near(a: String, b: String): Boolean {
        val allowed = minOf(a.length, b.length) / LETTERS_PER_SLIP
        if (kotlin.math.abs(a.length - b.length) > allowed) return false
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length)
                next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length] <= allowed
    }

    private const val ENOUGH = 2
    private const val LONG = 4
    private const val LETTERS_PER_SLIP = 3
}
