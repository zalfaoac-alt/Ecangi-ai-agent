package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.composio.ComposioDiscovery
import java.util.concurrent.ConcurrentHashMap

/**
 * What one tool search was allowed to do when it began, and the connections it opened. A module switched off, or the
 * owner's Stop, ends the matching half for good; switching back on starts a new search, never this one again.
 */
internal class SearchScope(private val composioAllowed: () -> Boolean, private val serversAllowed: () -> Boolean) {
    val composio = ComposioDiscovery(composioAllowed)
    private val calls: MutableSet<okhttp3.Call> = ConcurrentHashMap.newKeySet()
    @Volatile private var ended = false

    fun composioLive(): Boolean = composio.isLive()

    fun serversLive(): Boolean = !ended && serversAllowed()

    /** Taken away by the owner, unlike a search that only ran out of time and keeps what it found. */
    fun composioRevoked(): Boolean = !composioAllowed()
    fun serversRevoked(): Boolean = !serversAllowed()

    /** Remembers a registry request, so that [cancelServers] can end it. */
    fun opened(call: okhttp3.Call) {
        calls += call
        if (ended) call.cancel()
    }

    fun cancelServers() {
        ended = true
        calls.forEach { it.cancel() }
    }
}
