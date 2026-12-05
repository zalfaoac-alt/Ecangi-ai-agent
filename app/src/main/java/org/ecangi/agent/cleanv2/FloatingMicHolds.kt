package org.ecangi.agent.cleanv2

import android.os.SystemClock
import org.ecangi.agent.iaaa.screen.EagleAccessibilityService

/**
 * Main-thread ownership of the existing pause, not of permissions. Dictation and talk each
 * protect their whole lifetime; a release can only remove the caller's own hold.
 */
internal class FloatingMicHolds(
    private val now: () -> Long,
    private val pauseOverlay: (Boolean) -> Boolean
) {
    companion object { const val MIC_SETTLE_MS = 500L }

    private val holders = mutableSetOf<Any>()
    private var safeAfter = 0L

    fun hold(owner: Any): Long {
        val alreadyHeld = holders.isNotEmpty()
        holders += owner
        if (!alreadyHeld) synchronizeOverlay()
        return (safeAfter - now()).coerceIn(0L, MIC_SETTLE_MS)
    }

    fun release(owner: Any) {
        if (!holders.remove(owner) || holders.isNotEmpty()) return
        safeAfter = 0
        pauseOverlay(false)
    }

    /** Called after the same accessibility service reconnects and builds a new overlay. */
    fun overlayConnected() {
        if (holders.isNotEmpty()) synchronizeOverlay()
    }

    private fun synchronizeOverlay() {
        if (pauseOverlay(true)) safeAfter = now() + MIC_SETTLE_MS
    }
}

internal object FloatingMicOwnership {
    private val holds = FloatingMicHolds(SystemClock::elapsedRealtime) { paused ->
        EagleAccessibilityService.instance?.pauseFloatingMic(paused) == true
    }
    fun hold(owner: Any) = holds.hold(owner)
    fun release(owner: Any) = holds.release(owner)
    fun overlayConnected() = holds.overlayConnected()
}
