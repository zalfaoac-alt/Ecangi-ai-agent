package org.ecangi.agent

import kotlinx.coroutines.flow.StateFlow

interface VoiceProvider {
    val state: StateFlow<VoiceState>
    val level: StateFlow<Float>
    fun start(locale: String)
    fun stop()
    fun dispose()
}
