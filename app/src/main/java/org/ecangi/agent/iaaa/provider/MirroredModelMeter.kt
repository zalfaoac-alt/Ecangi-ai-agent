package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.spend.SpendMeter
import java.time.Instant

/** Keeps the aggregate and its profile/quota-group ledgers conservative at every crash cut point. */
internal class MirroredModelMeter(
    private val primary: ModelMeter,
    private val store: SpendMeter.Store,
    accounts: List<String>
) : ModelMeter by primary {
    private val mirrors = accounts.distinct()

    override fun after(micros: Long?) {
        primary.after(micros)
        val now = Instant.now()
        mirrors.forEach { store.record(it, now, micros) }
    }

    override fun beginAttempt(atMost: Long, at: Instant): ModelMeter.Attempt {
        val parent = primary.beginAttempt(atMost, at)
        val tickets = mutableListOf<SpendMeter.Store.Reservation>()
        try {
            // No wire can leave until all durable holds exist, sampled at the same time.
            mirrors.forEach { tickets += store.reserve(it, at, atMost) {} }
        } catch (e: Exception) {
            tickets.forEach { store.finish(it, null, false) }
            parent.release()
            throw e
        }
        return object : ModelMeter.Attempt {
            override fun settle(micros: Long?) {
                parent.settle(micros)
                tickets.forEach { store.finish(it, micros, micros == null) }
            }
            override fun release() {
                parent.release()
                tickets.forEach { store.finish(it, null, false) }
            }
        }
    }
}
