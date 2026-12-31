package org.ecangi.agent.iaaa.composio

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okhttp3.Call
import okhttp3.Response
import org.ecangi.agent.iaaa.mcp.McpFailure
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * The authority and the open connections of one tool search. [live] is asked before every request, including a new
 * session and a repeat, so a search begun before a stop never sends again, even after a quick re-enable.
 */
internal class ComposioDiscovery(private val live: () -> Boolean) {
    private val calls: MutableSet<Call> = ConcurrentHashMap.newKeySet()
    private val connections: MutableSet<Closeable> = ConcurrentHashMap.newKeySet()
    @Volatile private var ended = false

    fun isLive(): Boolean = !ended && live()

    fun requireLive() { if (!isLive()) throw McpFailure("SWITCHED_OFF") }

    /** Registered before it runs: whoever ends the search afterwards finds this call and cancels it. */
    fun <T> track(call: Call, block: () -> T): T {
        calls += call
        open += this
        if (ended) call.cancel()
        return try { block() } finally { calls -= call; if (calls.isEmpty()) open -= this }
    }

    /** A connection that is no HTTP call (mail); it is closed with the others. */
    fun opened(connection: Closeable) {
        connections += connection
        if (ended) close(connection)
    }

    private fun close(connection: Closeable) { runCatching { connection.close() } }

    fun cancel() {
        ended = true
        calls.forEach { it.cancel() }
        connections.forEach(::close)
    }

    companion object {
        private val open: MutableSet<ComposioDiscovery> = ConcurrentHashMap.newKeySet()

        /** The owner's Stop, or Composio switched off: every search in flight ends now. */
        fun cancelAll() { open.toList().forEach { it.cancel() } }
    }
}

/** The calls of the blocking connector work on this thread, so that Stop can end them. */
internal object ComposioCalls {
    private val current = ThreadLocal<ComposioDiscovery>()

    fun <T> within(calls: ComposioDiscovery, block: () -> T): T {
        val previous = current.get()
        current.set(calls)
        return try { block() } finally { if (previous == null) current.remove() else current.set(previous) }
    }

    /** [work] for another thread that still belongs to the request of this one, so its Stop reaches it there too. */
    fun <T> carried(work: () -> T): () -> T = current.get()?.let { calls -> { within(calls, work) } } ?: work

    fun opened(connection: Closeable) { current.get()?.opened(connection) }

    fun <T> exchange(call: Call, read: (Response) -> T): T {
        val calls = current.get() ?: return call.execute().use(read)
        return calls.track(call) { call.execute().use(read) }
    }
}

/**
 * STR-06: blocking connector work that ends with the request. An interrupted thread does not leave a socket read, so
 * the open connection itself is cancelled; the caller then sees his cancellation, never a made-up network failure.
 */
internal suspend fun <T> stoppableExchange(block: () -> T): T = coroutineScope {
    val calls = ComposioDiscovery { true }
    val watch = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { calls.cancel() }
    }
    try {
        runInterruptible(Dispatchers.IO) { ComposioCalls.within(calls, block) }
    } catch (e: IOException) {
        ensureActive()
        throw e
    } finally {
        watch.cancel()
    }
}
