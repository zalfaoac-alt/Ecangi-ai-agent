package org.ecangi.agent.cleanv2.voice

import androidx.compose.runtime.saveable.Saver

/**
 * Pure: which unsent words came from the microphone (VOI-15). Typed words are kept as a draft; dictated ones only if he
 * allows it. He may edit, cut or move what he dictated, so the box is never compared with whole sentences: as long as
 * any trace of a dictated word is in it, only what he had typed before dictating, and left untouched, is stored.
 * No sound is ever kept: Eagle receives words from the phone's recognizer, never audio.
 */
internal class DictatedWords {
    private var typed: String? = null
    private val said = linkedSetOf<String>()

    /** [before] is the message box when he tapped the microphone. */
    @Synchronized fun begin(before: String) { if (typed == null || !traced(before)) typed = before }

    /** The sentence as heard so far. Words of an earlier version count too: he may have edited that one. */
    @Synchronized fun heard(words: String) { said += split(words) }

    /** Sent, or left behind with its chat. An empty box is no reason: words he cut can be pasted back. */
    @Synchronized fun forget() { typed = null; said.clear() }

    /** What may be written to the phone's storage for a box that now holds [box]. */
    @Synchronized
    fun forStorage(box: String, allowed: Boolean): String =
        if (allowed || !traced(box)) box else box.commonPrefixWith(typed.orEmpty())

    /** Two neighbouring letters of a dictated word are a trace. Too careful costs a draft, too lax his privacy. */
    private fun traced(box: String): Boolean {
        if (said.isEmpty()) return false
        val plain = box.lowercase()
        val single = split(box).filter { it.length == 1 }
        return said.any { word ->
            word.windowed(TRACE, partialWindows = word.length < TRACE).any { it in plain } || single.any { it in word }
        }
    }

    private fun split(text: String): List<String> =
        text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
            .split(' ').filter { it.isNotEmpty() }

    /** What must live as long as the box itself when Android closes Eagle and opens it again. */
    @Synchronized fun snapshot(): List<String> = typed?.let { listOf(it) + said }.orEmpty()

    @Synchronized fun restore(saved: List<String>) {
        if (typed != null || saved.isEmpty()) return
        typed = saved.first(); said += saved.drop(1)
    }

    companion object {
        private const val TRACE = 2

        /** The chat's message box. */
        val current = DictatedWords()

        /** The box and the knowledge of what was dictated in it come back together. */
        fun box(words: DictatedWords = current): Saver<String, ArrayList<String>> = Saver(
            save = { ArrayList(listOf(it) + words.snapshot()) },
            restore = { saved -> words.restore(saved.drop(1)); saved.first() })
    }
}
