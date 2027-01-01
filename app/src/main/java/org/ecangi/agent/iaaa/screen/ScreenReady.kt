package org.ecangi.agent.iaaa.screen

/**
 * After a press Eagle waits until the screen has settled, not for a fixed time: a quick page is read at once, and a
 * slow one is not read half drawn. A screen that never rests (a playing video) is read when the longest wait ends.
 */
internal object ScreenReady {
    const val FIRST_MS = 300L
    const val QUIET_MS = 400L
    const val LONGEST_MS = 8_000L
    private const val STEP_MS = 50L

    /** [lastChange] and [now] share one clock. True when the screen rested, false when the longest wait ended. */
    suspend fun await(first: Long, now: () -> Long, lastChange: () -> Long, pause: suspend (Long) -> Unit): Boolean {
        val start = now()
        pause(first)
        while (now() - lastChange() < QUIET_MS) {
            if (now() - start >= LONGEST_MS) return false
            pause(STEP_MS)
        }
        return true
    }
}
