package org.ecangi.agent.cleanv2.voice

/** The phone's speaking engine, as much of it as a reading needs. */
internal interface Speaker {
    /** False when the engine refused the text. */
    fun say(text: String, utterance: String, flush: Boolean): Boolean
    fun silence()
}

/** What is being read now, for the screen: the sentence and the word in it (VOI-11, VOI-14). */
internal data class ReadingNow(
    val messageId: String, val speaking: Boolean, val text: String = "", val word: IntRange? = null,
    val place: Int = 0, val count: Int = 0
)

/**
 * One answer read aloud, sentence by sentence. The engine holds the sentence being heard and the next one, never the
 * whole answer, so stopping leaves nothing behind that could still be spoken (VOI-09, VOI-10). Main thread only.
 */
internal class Reading(
    private val id: String, private val messageId: String, private val sentences: List<String>,
    private val speaker: Speaker, private val show: (ReadingNow?) -> Unit, private val failed: () -> Unit
) {
    private var at = 0
    private var from = 0
    private var given = -1
    private var pass = 0
    private var word: IntRange? = null
    private var over = false
    private var lastStarted = -1
    private var lastEnded = -1

    fun start() = give(0, flush = true)

    fun stop() { over = true; speaker.silence(); show(null) }

    /** Another speed is heard at once: the sentence goes on from the word he was hearing. */
    fun again() {
        if (over) return
        from += word?.first ?: 0
        word = null
        pass++
        lastStarted = at - 1
        lastEnded = at - 1
        give(at, flush = true)
    }

    fun started(utterance: String) {
        val index = mine(utterance) ?: return
        if (index < at || index <= lastStarted || index <= lastEnded) return
        lastStarted = index
        if (index != at) { at = index; from = 0 }
        word = null
        publish()
        if (given <= index) give(index + 1, flush = false)
    }

    /** The engine is about to say these letters of the piece it was given. */
    fun range(utterance: String, start: Int, end: Int) {
        if (mine(utterance) != at || lastStarted != at || start < 0 || start >= end ||
            end > sentences[at].length - from) return
        word = start until end
        publish()
    }

    fun ended(utterance: String, spoken: Boolean) {
        val index = mine(utterance) ?: return
        if (index < at || index <= lastEnded) return
        if (!spoken) { fail(); return }
        lastEnded = index
        if (index == sentences.lastIndex) { over = true; show(null); return }
        // A terminal callback may arrive without start; continue exactly once, never replay the ended piece.
        at = index + 1
        from = 0
        word = null
        if (given <= index) give(index + 1, flush = false)
    }

    private fun give(index: Int, flush: Boolean) {
        if (over || index > sentences.lastIndex) return
        given = index
        val text = if (index == at) sentences[index].drop(from) else sentences[index]
        if (!speaker.say(text, "$id#$pass#$index", flush)) fail()
    }

    private fun fail() { if (!over) { stop(); failed() } }

    private fun publish() {
        val now = word?.let { it.first + from..it.last + from }
        show(ReadingNow(messageId, true, sentences[at], now, at + 1, sentences.size))
    }

    /** The sentence an engine message is about; null for an older reading or an older speed. */
    private fun mine(utterance: String): Int? {
        val parts = utterance.split('#')
        val current = !over && parts.size == PARTS && parts[0] == id && parts[1] == pass.toString()
        return if (current) parts[2].toIntOrNull()?.takeIf { it in 0..given && it in sentences.indices } else null
    }

    companion object {
        private const val PARTS = 3
        private const val SHORTEST = 12
        private val END = Regex("(?<=[.!?؟…؛])\\s+|\\n+")

        /** Whole sentences in order; very short ones join the next, and none is longer than the engine accepts. */
        fun sentences(text: String): List<String> {
            val out = mutableListOf<String>()
            var held = ""
            text.split(END).map { it.trim() }.filter { it.isNotEmpty() }.forEach { piece ->
                val joined = if (held.isEmpty()) piece else "$held $piece"
                if (joined.length < SHORTEST) held = joined else { out += VoiceOutput.chunks(joined); held = "" }
            }
            if (held.isNotEmpty()) out += held
            return out
        }
    }
}
