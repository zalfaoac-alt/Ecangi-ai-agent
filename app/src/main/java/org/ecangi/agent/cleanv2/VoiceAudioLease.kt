package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.screen.EagleAccessibilityService

/** Foreground audio displaces the floating mic until the owner explicitly starts it again. Main thread only. */
internal object VoiceAudioLease {
    private var foreground: Any? = null
    private var generation = 0L
    val occupied get() = foreground != null

    fun acquire(owner: Any): Boolean {
        if (foreground != null) return foreground === owner
        foreground = owner
        generation++
        EagleAccessibilityService.instance?.pauseFloatingMic(true)
        return true
    }

    fun whenReady(owner: Any, ready: () -> Unit) {
        val lease = generation
        val resume = { if (foreground === owner && generation == lease) ready() }
        EagleAccessibilityService.instance?.afterFloatingMicReleased(resume) ?: resume()
    }

    fun release(owner: Any) {
        if (foreground !== owner) return
        foreground = null
        EagleAccessibilityService.instance?.pauseFloatingMic(false)
    }
}
