package org.ecangi.agent.cleanv2.voice

/**
 * Pure: puts the words heard after what is in the message box. The recognizer sends the whole sentence again each time
 * it hears more, so the last version replaces the one before it; what he typed or corrected meanwhile stays.
 */
internal class DictationText(start: String) {
    private var base = start
    private var written = start
    private var heard = ""
    private var skip = 0

    /** The part of the box that came from the microphone in this sentence. */
    var added = ""
        private set

    fun next(current: String, words: String, final: Boolean): String {
        if (current != written) {  // he changed the box himself: his version counts, only newer words are added
            base = current
            skip = split(heard).size
        }
        heard = words
        added = split(words).drop(skip).joinToString(" ")
        written = VoiceText.mergeDictation(base, added)
        val result = written
        if (final) settle()
        return result
    }

    /** The sentence is over, or its recognizer failed: what was written so far stays. */
    fun settle() { base = written; heard = ""; skip = 0 }

    private fun split(text: String) = text.trim().split(SPACE).filter { it.isNotEmpty() }

    private companion object { val SPACE = Regex("\\s+") }
}
