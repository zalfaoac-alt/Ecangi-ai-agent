package org.ecangi.agent.iaaa.composio

import okhttp3.Call
import org.ecangi.agent.iaaa.mcp.McpFailure
import java.util.concurrent.ConcurrentHashMap

/**
 * The authority and the open connections of one tool search. [live] is asked before every request, including a new
 * session and a repeat, so a search begun before a stop never sends again, even after a quick re-enable.
 */
internal class ComposioDiscovery(private val live: () -> Boolean) {
    private val calls: MutableSet<Call> = ConcurrentHashMap.newKeySet()
    @Volatile private var ended = false

    fun isLive(): Boolean = !ended && live()

    fun requireLive() { if (!isLive()) throw McpFailure("SWITCHED_OFF") }

    /** Registered before it runs: whoever ends the search afterwards finds this call and cancels it. */
    fun <T> track(call: Call, block: () -> T): T {
        calls += call
        open += this
        return try { block() } finally { calls -= call; if (calls.isEmpty()) open -= this }
    }

    fun cancel() {
        ended = true
        calls.forEach { it.cancel() }
    }

    companion object {
        private val open: MutableSet<ComposioDiscovery> = ConcurrentHashMap.newKeySet()

        /** The owner's Stop, or Composio switched off: every search in flight ends now. */
        fun cancelAll() { open.toList().forEach { it.cancel() } }
    }
}
