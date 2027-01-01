package org.ecangi.agent.iaaa.perf

/**
 * Asks the screen's thread for a sign of life and measures how long the answer takes. When it is late, the place where
 * the thread stands is written down while it stands there: that is the evidence of the cause.
 */
internal class FreezeWatch(
    /** Puts a question at the end of the screen thread's queue; the answer is running it. */
    private val ask: (() -> Unit) -> Unit,
    private val where: () -> List<String>,
    private val found: (Freeze) -> Unit,
    private val limit: Long = FREEZE_MS,
    private val nanos: () -> Long = System::nanoTime
) {
    private val gate = Object()

    /** One question. Returns when it was answered, or when [active] turned false. */
    fun round(active: () -> Boolean = { true }) {
        val asked = nanos()
        var answeredAt = 0L
        ask { synchronized(gate) { answeredAt = nanos(); gate.notifyAll() } }
        var place: List<String>? = null
        synchronized(gate) {
            while (answeredAt == 0L && active()) {
                gate.wait(STEP_MS)
                if (answeredAt == 0L && place == null && passed(asked, nanos()) >= limit) place = where()
            }
        }
        val took = passed(asked, answeredAt)
        if (answeredAt != 0L && took >= limit) found(Freeze(took, place ?: emptyList()))
    }

    private fun passed(from: Long, to: Long) = (to - from) / NANOS

    companion object {
        /** Android calls a frame that takes this long "frozen". */
        const val FREEZE_MS = 700L
        private const val STEP_MS = 100L
        private const val NANOS = 1_000_000L
    }
}
