package org.ecangi.agent.iaaa.screen

/** Ephemeral, presentation-only: an activity marker is never evidence of a successful action. */
internal class ScreenActivitySignal {
    enum class Operation { READ, TAP, TYPE, SWIPE }
    enum class Phase { ACTIVE, RECENT }
    data class State(val operation: Operation, val phase: Phase, val expiresAt: Long)
    data class Lease internal constructor(val id: Long)

    private data class Mark(val lease: Lease, val app: String, val state: State)
    private var sequence = 0L
    private var current: Mark? = null

    @Synchronized fun begin(app: String, operation: Operation, now: Long): Lease {
        val lease = Lease(++sequence)
        current = Mark(lease, app, State(operation, Phase.ACTIVE, now + 3_000))
        return lease
    }

    @Synchronized fun finish(lease: Lease, now: Long) {
        val mark = current?.takeIf { it.lease == lease } ?: return
        current = mark.takeIf { now < it.state.expiresAt }?.copy(
            state = mark.state.copy(phase = Phase.RECENT, expiresAt = now + 700)
        )
    }

    @Synchronized fun abandon(lease: Lease) {
        if (current?.lease == lease) current = null
    }

    @Synchronized fun onWindow(app: String) {
        if (current?.app != app) current = null
    }

    @Synchronized fun clear() { current = null }

    @Synchronized fun state(now: Long): State? {
        if (current?.state?.expiresAt?.let { now >= it } == true) current = null
        return current?.state
    }
}
