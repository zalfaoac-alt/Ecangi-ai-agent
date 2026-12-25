package org.ecangi.agent.iaaa.spend

import java.time.Instant

/**
 * The most one request can cost, known before it is sent. A reply that is lost (no network, Stop, an outage) may have
 * been charged, and nobody says how much. Counting this bound keeps the owner's budget safe, and one lost reply does
 * not close his paid provider for the rest of the month.
 */
internal data class SpendBound(val micros: Long) {
    companion object {
        /** A Monday morning: the dearest hours of the price table. */
        private val DEAREST = Instant.parse("2026-12-14T07:00:00Z")

        /** A token is never shorter than one byte. Null for a model without a price here: then there is no bound. */
        fun of(model: String, requestBytes: Long, outputTokens: Long): SpendBound? =
            SpendMeter.costMicros(model, DEAREST, requestBytes, 0, outputTokens)?.let(::SpendBound)
    }
}

/** Requests on their way: together they do not pass a budget that each of them alone would still find open. */
internal class SpendInFlight {
    private var micros = 0L

    /** [refused] sees what is on its way and this request's own bound, and throws when it may not leave. */
    @Synchronized fun enter(bound: SpendBound?, refused: (Long, Long?) -> Unit): () -> Unit {
        refused(micros, bound?.micros)
        val mine = bound?.micros ?: 0L
        micros += mine
        val open = java.util.concurrent.atomic.AtomicBoolean(true)
        return { if (open.compareAndSet(true, false)) leave(mine) }
    }

    @Synchronized private fun leave(mine: Long) { micros -= mine }
}
