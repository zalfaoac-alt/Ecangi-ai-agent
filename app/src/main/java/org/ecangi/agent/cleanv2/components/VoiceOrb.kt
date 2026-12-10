package org.ecangi.agent.cleanv2.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The live loudness of the owner's voice, from the speech recogniser (0 = silent, 1 = loud). */
object VoiceLevel {
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level
    /** Pure: Android reports about -2 dB (silence) to 10 dB (loud speech). */
    fun normalize(rmsdB: Float): Float = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
    fun mic(rmsdB: Float) { _level.value = normalize(rmsdB) }
}

internal enum class OrbMode { LISTENING, SPEAKING, IDLE }

/** Pure: which state the orb shows; Eagle's own voice wins over the microphone. */
internal fun orbMode(listening: Boolean, speaking: Boolean): OrbMode = when {
    speaking -> OrbMode.SPEAKING
    listening -> OrbMode.LISTENING
    else -> OrbMode.IDLE
}

/**
 * Owner's choice (Dec 10 2026): while he talks, a sky-blue orb breathes with his voice so he knows he is heard;
 * while Eagle answers aloud, a violet orb pulses with it. Nothing is drawn when no voice is active.
 */
@Composable
fun VoiceOrb(listening: Boolean, speaking: Boolean) {
    val eagleVoice by org.ecangi.agent.cleanv2.TtsManager.voicePlaying.collectAsState()
    val mic by VoiceLevel.level.collectAsState()
    val mode = orbMode(listening, speaking || eagleVoice)
    if (mode == OrbMode.IDLE) return
    val wave = rememberInfiniteTransition(label = "orb")
    val phase by wave.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "phase")
    // Eagle's speech has no level from Android's voice engine: a steady speaking rhythm stands in for it.
    val target = if (mode == OrbMode.SPEAKING) 0.35f + 0.45f * phase else mic
    val level by animateFloatAsState(target, tween(120), label = "level")
    val core = if (mode == OrbMode.SPEAKING) Color(0xFF7C3AED) else MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().height(96.dp).testTag("eagle-voice-orb"), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(96.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            val base = size.minDimension * 0.22f
            for (ring in 3 downTo 1) {
                val r = base + ring * size.minDimension * 0.08f * (0.4f + level)
                drawCircle(core.copy(alpha = 0.10f * (4 - ring)), radius = r, center = c)
            }
            drawCircle(Brush.radialGradient(listOf(Color.White, core), center = c, radius = base * (1f + 0.35f * level)),
                radius = base * (1f + 0.35f * level), center = c)
        }
        Text(if (mode == OrbMode.SPEAKING) "🔊" else "🎙", Modifier.padding(top = 0.dp), color = Color.White)
    }
}
