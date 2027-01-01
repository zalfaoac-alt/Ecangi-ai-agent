package org.ecangi.agent.iaaa.phone

import kotlinx.coroutines.CompletableDeferred

/** Only a fresh matching window event can complete this ephemeral, per-launch observation. */
internal class WindowLaunchProbe {
    companion object { const val WAIT_MS = 1_500L }
    class Ticket internal constructor(val expected: String, val since: Long,
                                       val observed: CompletableDeferred<Boolean> = CompletableDeferred())
    private var pending: Ticket? = null

    @Synchronized fun begin(expected: String, since: Long): Ticket? {
        if (pending != null) return null
        return Ticket(expected, since).also { pending = it }
    }

    @Synchronized fun expects(pkg: String): Boolean = pending?.expected == pkg

    @Synchronized fun observe(pkg: String, eventAt: Long, now: Long) {
        val t = pending ?: return
        if (pkg == t.expected && eventAt in t.since..now && now - t.since in 0..WAIT_MS)
            t.observed.complete(true)
    }

    @Synchronized fun end(ticket: Ticket) {
        if (pending === ticket) {
            pending = null
            ticket.observed.complete(false)
        }
    }

    @Synchronized fun clear() { pending?.let(::end) }
}
