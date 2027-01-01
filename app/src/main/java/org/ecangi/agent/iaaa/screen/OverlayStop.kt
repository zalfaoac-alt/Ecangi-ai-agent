package org.ecangi.agent.iaaa.screen

/** What the Stop button does, however it is pressed: by a finger, by a screen reader or by a switch. */
internal object OverlayStop {
    /** Stops. When Eagle is already stopped it only makes sure that the stop is written down; it never starts again. */
    fun pressed() {
        if (!ScreenPolicy.stopped.get() || !ScreenPolicy.ownerStopDurable.value) ScreenPolicy.stopAll(byOwner = true)
    }

    /** Held down after a stop: Eagle goes on. While it runs, holding changes nothing. */
    fun held() {
        if (ScreenPolicy.stopped.get()) ScreenPolicy.resume(byOwner = true)
    }
}
