package org.ecangi.agent.iaaa.screen

/**
 * Ties one screen operation to the moment it was admitted. Any owner Stop or any switch-off of screen control since
 * then ends it for good, so switching back on allows new work but never revives an old tap, typing or reading.
 */
internal class ScreenPermit private constructor(private val stops: Long, private val switchOffs: Long) {
    fun valid(): Boolean = !ScreenPolicy.stopped.get() && !ScreenPolicy.moduleOff.get() &&
        stops == ScreenPolicy.stops && switchOffs == offs.get()

    companion object {
        /** How many times screen control was switched off; switching it on never lowers it. */
        private val offs = java.util.concurrent.atomic.AtomicLong()

        /** Taken before the first check of an operation, so nothing can slip between admission and dispatch. */
        fun take() = ScreenPermit(ScreenPolicy.stops, offs.get())

        /** Counted before the flag is raised: an operation admitted earlier is ended even by a quick off and on. */
        fun switchOff() { offs.incrementAndGet(); ScreenPolicy.moduleOff.set(true) }
    }
}
