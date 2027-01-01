package org.ecangi.agent.cleanv2.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * Owner's choice (Dec 10 2026): every button should feel like a real button. While pressed it sinks a little
 * (spring scale) and the phone gives a short tick (haptic) when the press is accepted.
 */
internal object PressFeedback {
    const val PRESSED_SCALE = 0.92f
    /** Pure: the scale a control is drawn at. */
    fun scale(pressed: Boolean, enabled: Boolean): Float = if (pressed && enabled) PRESSED_SCALE else 1f
}

@Composable
private fun pressScale(source: MutableInteractionSource, enabled: Boolean): Float {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(PressFeedback.scale(pressed, enabled),
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "press")
    return scale
}

/** A clickable surface that sinks while pressed and ticks on click. */
fun Modifier.pressable(enabled: Boolean = true, label: String? = null, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val scale = pressScale(source, enabled)
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(source, ripple(), enabled = enabled, onClickLabel = label, role = androidx.compose.ui.semantics.Role.Button) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
}

/** Material icon button with the same sink-and-tick feedback. */
@Composable
fun PressIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(), content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val scale = pressScale(source, enabled)
    IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() },
        modifier = modifier.graphicsLayer { scaleX = scale; scaleY = scale }, enabled = enabled, colors = colors, interactionSource = source,
        content = content)
}
