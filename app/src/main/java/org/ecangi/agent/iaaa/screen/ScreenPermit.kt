package org.ecangi.agent.iaaa.screen

/**
 * Ties one screen operation to the moment it was admitted. Any owner Stop or any switch-off of screen control since
 * then ends it for good, so switching back on allows new work but never revives an old tap, typing or reading.
 */
internal class ScreenPermit private constructor(private val stops: Long, private val switchOffs: Long) {
    fun valid(): Boolean = !ScreenPolicy.stopped.get() && !ScreenPolicy.moduleOff.get() &&
        stops == ScreenPolicy.stops && switchOffs == ScreenPolicy.switchOffs

    companion object {
        /** Taken before the first check of an operation, so nothing can slip between admission and dispatch. */
        fun take() = ScreenPermit(ScreenPolicy.stops, ScreenPolicy.switchOffs)
    }
}
