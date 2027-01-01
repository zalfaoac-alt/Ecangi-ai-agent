package org.ecangi.agent.iaaa.stream

import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Receiver of the reply text while the model is still writing it. The text comes from the provider's real incoming
 * data (server-sent events); nothing here animates a finished reply. The screen shows it as a draft only: the
 * checked, final answer always replaces it.
 *
 * What was written before the connection broke is remembered ([unfinished]), and after [close] nothing more reaches
 * the screen, however late it arrives.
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

    /** The names given to his private values in the running request; the screen shows the values. */
    @Volatile internal var names: org.ecangi.agent.iaaa.governance.Pseudonyms? = null

    private var lastText = ""
    private var lastAt = 0L
    private var raw = ""
    private var earlier = ""
    private var closed = false

    /** Offers the raw reply so far; the visible part is derived and sent at most every [MIN_GAP_MILLIS]. */
    @Synchronized fun offer(raw: String) {
        if (closed) return
        this.raw = names?.written(raw) ?: raw
        val now = clock()
        if (now - lastAt < MIN_GAP_MILLIS) return
        val text = PartialAnswer.visible(this.raw)
        if (text != lastText) push(text, now)
    }

    /** Sends the latest text even when it is inside the gap, so the last words are never held back. */
    @Synchronized fun flush(raw: String) {
        if (closed) return
        this.raw = names?.back(raw) ?: raw
        val text = PartialAnswer.visible(this.raw)
        if (text != lastText) push(text, clock())
    }

    /** A new request starts (a retry, or a correction): the earlier draft leaves the screen, but is not forgotten. */
    @Synchronized fun reset() {
        if (closed) return
        earlier = unfinished()
        clear()
    }

    /** The draft was not an answer (the model asked for a tool, or refused): nothing of it is kept. */
    @Synchronized fun withdraw() {
        if (closed) return
        earlier = ""
        clear()
    }

    /** The turn has ended or was stopped: text that arrives later is dropped. */
    @Synchronized fun close() {
        closed = true
    }

    /** The most that was written and never completed; when a retry broke sooner than the first try, the first one. */
    @Synchronized fun unfinished(): String =
        PartialAnswer.visible(raw).let { if (it.trim().length >= earlier.trim().length) it else earlier }

    private fun clear() {
        raw = ""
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
