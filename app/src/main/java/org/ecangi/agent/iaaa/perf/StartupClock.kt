package org.ecangi.agent.iaaa.perf

/**
 * From the moment Android creates Eagle's process, or opens its window again, until he can write. A process that was
 * started for a reminder or a background job was not waited for: opening the window later is a warm start.
 */
internal class StartupClock(private val processAt: Long, private val now: () -> Long) {
    data class Start(val cold: Boolean, val ms: Long)

    private var background = false
    private var windowAt: Long? = null
    private var first = true

    /** The main thread finished what the process was created for. No window by now: he did not open Eagle. */
    @Synchronized fun processReady() { if (first && windowAt == null) background = true }

    @Synchronized fun windowCreated() { windowAt = now() }

    /** The chat is on the screen and takes his words. Counted once for each opening. */
    @Synchronized fun usable(): Start? {
        val from = windowAt ?: return null
        val cold = first && !background
        first = false
        windowAt = null
        return Start(cold, (now() - if (cold) processAt else from).coerceAtLeast(0))
    }

    /** Closed, or covered by the lock, before it was usable: not a measure of speed. */
    @Synchronized fun left() { if (windowAt != null) { windowAt = null; first = false } }
}
