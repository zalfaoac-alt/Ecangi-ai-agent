package org.ecangi.agent.voice.live

/** Decides whether to ask once for battery-optimisation exemption, so the voice service survives app switches. */
internal object BatteryExemption {
    fun shouldAsk(ignoringOptimizations: Boolean, alreadyAsked: Boolean): Boolean = !ignoringOptimizations && !alreadyAsked
}
