package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.screen.EagleAccessibilityService

/** Foreground audio displaces the floating mic until the owner explicitly starts it again. Main thread only. */
internal object VoiceAudioLease {
    private var foreground: Any? = null
    val occupied get() = foreground != null

    fun acquire(owner: Any): Boolean {
        if (foreground != null) return foreground === owner
        foreground = owner
        EagleAccessibilityService.instance?.pauseFloatingMic(true)
        return true
    }

    fun release(owner: Any) {
        if (foreground !== owner) return
        foreground = null
        EagleAccessibilityService.instance?.pauseFloatingMic(false)
    }
}
