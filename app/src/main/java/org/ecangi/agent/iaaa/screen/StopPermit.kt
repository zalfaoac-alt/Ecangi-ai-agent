package org.ecangi.agent.iaaa.screen

/** Ties one operation to the time it began, so that Resume allows new work but never revives the old. */
internal object StopPermit {
    /**
     * Taken when an operation begins; its last step runs through it, in one step with Stop. Any Stop since then ends
     * the permit for good.
     */
    fun take(): (() -> Boolean) -> Boolean {
        val issued = synchronized(ScreenPolicy) { ScreenPolicy.stops.takeIf { !ScreenPolicy.stopped.get() } }
        return { begin -> synchronized(ScreenPolicy) { issued == ScreenPolicy.stops && begin() } }
    }
}
