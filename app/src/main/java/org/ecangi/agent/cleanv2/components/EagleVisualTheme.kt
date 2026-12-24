package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.ecangi.agent.cleanv2.TextSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag

/**
 * Owner's choice (Dec 10 2026): a bright, restful sky-blue look on soft white, following Material 3 light-theme
 * guidance (text contrast at least 4.5:1 on its background). Names are kept so every screen follows the new colors.
 */
internal object EaglePalette {
    val Abyss = Color(0xFFFFFFFF)          // text and icons on a filled sky-blue or green button
    val Navy = Color(0xFFE6F4FE)           // soft sky wash at the top of the screen
    val WorkspaceGlow = Color(0xFFF4FAFF)
    val Panel = Color(0xFFFFFFFF)          // cards and dialogs
    val Raised = Color(0xFFE8F3FD)         // tiles and raised chips
    val Ink = Color(0xFF0F2A44)            // main text
    val Subtle = Color(0xFF4E6A85)         // secondary text
    val Cyan = Color(0xFF0369A1)           // sky blue, primary actions
    val Violet = Color(0xFF6366F1)
    val Amber = Color(0xFFB45309)          // warnings, readable on white
    val Green = Color(0xFF047857)
    val Outline = Color(0xFFC7DDF0)
    val Background = Color(0xFFF3F9FF)
}

private val eagleThemeColors = lightColorScheme(
    primary = EaglePalette.Cyan, onPrimary = EaglePalette.Abyss,
    primaryContainer = Color(0xFFD7EEFC), onPrimaryContainer = EaglePalette.Ink,
    secondary = EaglePalette.Violet, tertiary = EaglePalette.Amber,
    background = EaglePalette.Background, onBackground = EaglePalette.Ink,
    surface = EaglePalette.Panel, onSurface = EaglePalette.Ink,
    surfaceVariant = EaglePalette.Raised, onSurfaceVariant = EaglePalette.Subtle,
    outline = EaglePalette.Outline, surfaceContainer = EaglePalette.Panel,
    surfaceContainerHigh = EaglePalette.Raised
)

@Composable
internal fun EagleVisualTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember(context) { TextSize.load(context); true }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * TextSize.scale)) {
        MaterialTheme(colorScheme = eagleThemeColors) {
            Box(Modifier.fillMaxSize().testTag("eagle-navy-gradient")
                .background(Brush.verticalGradient(listOf(EaglePalette.Navy, EaglePalette.WorkspaceGlow,
                    EaglePalette.Background, Color.White)))) {
                content()
            }
        }
    }
}
