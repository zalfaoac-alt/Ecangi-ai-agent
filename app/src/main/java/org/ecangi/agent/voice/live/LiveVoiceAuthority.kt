package org.ecangi.agent.voice.live

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.Locale

/**
 * One observed microphone utterance authorizes at most one general Eagle turn.
 * Gemini's tool arguments alone are NOT authorization. The receiver stays live
 * while a worker waits for an independently arriving transcript.
 */
internal class LiveVoiceAuthority {
    private data class Proof(val epoch: Long, val text: String, val time: Long, val used: Boolean = false)
    private val state = MutableStateFlow(Proof(0, "", -1))
    @Synchronized fun input(fragment: String, now: Long) {
        if (fragment.isBlank()) return
        val old = state.value
        if (old.used) return
        val fresh = old.time >= 0 && now - old.time in 0..5000
        val prefix = if (fresh) old.text else ""
        val merged = when {
            prefix.isEmpty() -> fragment
            normalize(fragment).startsWith(normalize(prefix)) -> fragment
            prefix.endsWith(fragment) -> prefix
            else -> prefix + fragment
        }
        // Overflow must never turn a partial transcript into an authorized command.
        state.value = Proof(old.epoch, if (merged.length <= 4000) merged else "", now)
    }
    /**
     * True only when this request is what the owner just said: most of its words occur in the freshly heard speech.
     * The heard speech is consumed, so it can authorise exactly one request; anything else asks for approval.
     */
    @Synchronized fun claimHeard(question: String, now: Long): Boolean {
        val proof = state.value
        if (proof.used || proof.time < 0 || now - proof.time !in 0..30_000) return false
        val wanted = words(question)
        if (wanted.isEmpty()) return false
        val heard = words(proof.text).toSet()
        if (wanted.count { it in heard } * 10 < wanted.size * 6) return false
        state.value = proof.copy(used = true)
        return true
    }
    private fun words(text: String) = normalize(text).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }

    @Synchronized fun nextTurn() {
        state.value = Proof(state.value.epoch + 1, "", -1)
    }
    private fun matches(proof: Proof, wanted: String, now: Long): Boolean =
        !proof.used && proof.time >= 0 && now - proof.time in 0..12000 &&
            wanted.isNotBlank() && normalize(proof.text) == wanted

    suspend fun claim(question: String, clock: () -> Long): Boolean {
        val wanted = normalize(question)
        if (wanted.isBlank()) return false
        val epoch = state.value.epoch
        return withTimeoutOrNull(2200L) {
            val observed = state.first { it.epoch != epoch || matches(it, wanted, clock()) }
            if (observed.epoch != epoch) return@withTimeoutOrNull false
            // A tool call can arrive before the last transcription fragment.
            // Require the matching snapshot to remain unchanged briefly.
            delay(180)
            synchronized(this@LiveVoiceAuthority) {
                val current = state.value
                if (current == observed && matches(current, wanted, clock())) {
                    state.value = current.copy(used = true)
                    true
                } else false
            }
        } ?: false
    }

    companion object {
        internal fun normalize(value: String): String =
            Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
                .replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
                .replace(Regex("[أإآ]"), "ا").replace('ى', 'ي')
                .replace(Regex("[.!؟?،,؛:]+$"), "").trim()
                .replace(Regex("\\s+"), " ")
    }
}
