package org.ecangi.agent.cleanv2.components

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.ecangi.agent.cleanv2.TextSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.testTag

/**
 * Owner's choice (Dec 10 2026): a bright, restful sky-blue look on soft white, with a night version of the same
 * colours (text contrast at least 4.5:1 on its background in both). Names are kept so every screen follows.
 */
internal object EaglePalette {
    /** True while the night colours are drawn; every screen that reads a colour follows a change at once. */
    var dark by mutableStateOf(false)

    private fun pick(day: Long, night: Long) = Color(if (dark) night else day)

    val Abyss get() = pick(0xFFFFFFFF, 0xFF06202F)          // text and icons on a filled sky-blue or green button
    val Navy get() = pick(0xFFE6F4FE, 0xFF0C1826)           // soft wash at the top of the screen
    val WorkspaceGlow get() = pick(0xFFF4FAFF, 0xFF0B1623)
    val Panel get() = pick(0xFFFFFFFF, 0xFF132234)          // cards and dialogs
    val Raised get() = pick(0xFFE8F3FD, 0xFF1D3147)         // tiles and raised chips
    val Ink get() = pick(0xFF0F2A44, 0xFFE6F0FA)            // main text
    val Subtle get() = pick(0xFF4E6A85, 0xFFA9BED3)         // secondary text
    val Cyan get() = pick(0xFF0369A1, 0xFF7CC8F5)           // sky blue, primary actions
    val Violet get() = pick(0xFF6366F1, 0xFFA5A8FF)
    val Amber get() = pick(0xFFB45309, 0xFFFBBF6B)          // warnings, readable on the panel
    val Green get() = pick(0xFF047857, 0xFF5EDDB0)
    val Red get() = pick(0xFFB91C1C, 0xFFFF9B93)
    val Sky get() = pick(0xFFD7EEFC, 0xFF1B4664)
    val Outline get() = pick(0xFFC7DDF0, 0xFF3A536C)
    val Background get() = pick(0xFFF3F9FF, 0xFF0A1420)
}

private fun eagleColors(dark: Boolean) = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = EaglePalette.Cyan, onPrimary = EaglePalette.Abyss,
    primaryContainer = EaglePalette.Sky, onPrimaryContainer = EaglePalette.Ink,
    secondary = EaglePalette.Violet, tertiary = EaglePalette.Amber,
    background = EaglePalette.Background, onBackground = EaglePalette.Ink,
    surface = EaglePalette.Panel, onSurface = EaglePalette.Ink,
    surfaceVariant = EaglePalette.Raised, onSurfaceVariant = EaglePalette.Subtle,
    outline = EaglePalette.Outline, surfaceContainer = EaglePalette.Panel,
    surfaceContainerHigh = EaglePalette.Raised
).let {
    if (!dark) it else it.copy(surfaceContainerLowest = EaglePalette.Background, surfaceContainerLow = EaglePalette.Panel,
        surfaceContainerHighest = EaglePalette.Raised, secondaryContainer = EaglePalette.Sky,
        onSecondaryContainer = EaglePalette.Ink, outlineVariant = EaglePalette.Outline, error = EaglePalette.Red)
}

/** The bars of the phone follow the colours of the screen between them. */
private fun paintBars(activity: Activity, dark: Boolean) {
    activity.window.statusBarColor = EaglePalette.Navy.toArgb()
    activity.window.navigationBarColor = EaglePalette.Panel.toArgb()
    WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
        isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
    }
}

@Composable
internal fun EagleVisualTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember(context) { TextSize.load(context); ThemeChoice.load(context); true }
    val dark = ThemeChoice.dark(ThemeChoice.mode, isSystemInDarkTheme())
    if (EaglePalette.dark != dark) EaglePalette.dark = dark
    SideEffect { (context as? Activity)?.let { paintBars(it, dark) } }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * TextSize.scale)) {
        MaterialTheme(colorScheme = eagleColors(dark)) {
            Box(Modifier.fillMaxSize().testTag("eagle-navy-gradient")
                .background(Brush.verticalGradient(listOf(EaglePalette.Navy, EaglePalette.WorkspaceGlow,
                    EaglePalette.Background, EaglePalette.Panel)))) {
                CompositionLocalProvider(LocalContentColor provides EaglePalette.Ink, content = content)
            }
        }
    }
}
