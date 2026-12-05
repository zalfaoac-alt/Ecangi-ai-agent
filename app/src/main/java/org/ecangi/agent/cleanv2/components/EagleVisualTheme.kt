package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag

internal object EaglePalette {
    val Abyss = Color(0xFF03101F)
    val Navy = Color(0xFF081B32)
    val WorkspaceGlow = Color(0xFF082743)
    val Panel = Color(0xFF122840)
    val Raised = Color(0xFF203650)
    val Ink = Color(0xFFF4F8FF)
    val Subtle = Color(0xFFACBED6)
    val Cyan = Color(0xFF62E7FF)
    val Violet = Color(0xFFB596FF)
    val Amber = Color(0xFFFFCF57)
    val Green = Color(0xFF73F1BB)
    val Outline = Color(0xFF3D5675)
}

private val eagleThemeColors = darkColorScheme(
    primary = EaglePalette.Cyan, onPrimary = EaglePalette.Abyss,
    primaryContainer = Color(0xFF123D55), onPrimaryContainer = EaglePalette.Ink,
    secondary = EaglePalette.Violet, tertiary = EaglePalette.Amber,
    background = EaglePalette.Abyss, onBackground = EaglePalette.Ink,
    surface = EaglePalette.Panel, onSurface = EaglePalette.Ink,
    surfaceVariant = EaglePalette.Raised, onSurfaceVariant = EaglePalette.Subtle,
    outline = EaglePalette.Outline, surfaceContainer = EaglePalette.Panel,
    surfaceContainerHigh = EaglePalette.Raised
)

@Composable
internal fun EagleVisualTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = eagleThemeColors) {
        Box(Modifier.fillMaxSize().testTag("eagle-navy-gradient")
            .background(Brush.verticalGradient(listOf(EaglePalette.Navy, EaglePalette.WorkspaceGlow,
                Color(0xFF101A36), EaglePalette.Abyss)))) {
            content()
        }
    }
}
