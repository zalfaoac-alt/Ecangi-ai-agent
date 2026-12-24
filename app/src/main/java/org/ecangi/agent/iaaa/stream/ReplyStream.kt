package org.ecangi.agent.iaaa.stream

import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Receiver of the reply text while the model is still writing it. The text comes from the provider's real incoming
 * data (server-sent events); nothing here animates a finished reply. The screen shows it as a draft only: the
 * checked, final answer always replaces it.
 */
class ReplyStream(
    private val sink: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ReplyStream> {
        const val MIN_GAP_MILLIS = 60L

        /** Marks the one model call whose reply is the answer to the owner (not a check or a rewrite). */
        suspend fun <T> round(block: suspend () -> T): T =
            if (coroutineContext[Key] == null) block() else withContext(Round()) { block() }

        /** The stream that may receive text in [context], or null when this call is not an answer round. */
        fun activeIn(context: CoroutineContext): ReplyStream? =
            context[Key]?.takeIf { context[Round.Key] != null }
    }

    class Round : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Round>
    }

    private var lastText = ""
    private var lastAt = 0L

    /** Offers the raw reply so far; the visible part is derived and sent at most every [MIN_GAP_MILLIS]. */
    fun offer(raw: String) {
        val text = PartialAnswer.visible(raw)
        val now = clock()
        if (text == lastText || now - lastAt < MIN_GAP_MILLIS) return
        push(text, now)
    }

    /** Sends the latest text even when it is inside the gap, so the last words are never held back. */
    fun flush(raw: String) {
        val text = PartialAnswer.visible(raw)
        if (text != lastText) push(text, clock())
    }

    /** A new request starts (a retry, or a tool round): the earlier draft is withdrawn. */
    fun reset() {
        lastText = ""
        lastAt = 0L
        sink("")
    }

    private fun push(text: String, now: Long) {
        lastText = text
        lastAt = now
        sink(text)
    }
}
