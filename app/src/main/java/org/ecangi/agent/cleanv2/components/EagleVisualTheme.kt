package org.ecangi.agent.cleanv2.components

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.unit.dp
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

    val Abyss get() = pick(day = 0xFFFFFFFF, night = 0xFF06202F)          // text and icons on a filled sky-blue or green button
    val Navy get() = pick(day = 0xFFE6F4FE, night = 0xFF0C1826)           // soft wash at the top of the screen
    val WorkspaceGlow get() = pick(day = 0xFFF4FAFF, night = 0xFF0B1623)
    val Panel get() = pick(day = 0xFFFFFFFF, night = 0xFF132234)          // cards and dialogs
    val Raised get() = pick(day = 0xFFE8F3FD, night = 0xFF1D3147)         // tiles and raised chips
    val Ink get() = pick(day = 0xFF0F2A44, night = 0xFFE6F0FA)            // main text
    val Subtle get() = pick(day = 0xFF4E6A85, night = 0xFFA9BED3)         // secondary text
    val Cyan get() = pick(day = 0xFF0369A1, night = 0xFF7CC8F5)           // sky blue, primary actions
    val Violet get() = pick(day = 0xFF4F46E5, night = 0xFFA5A8FF)
    val Amber get() = pick(day = 0xFFA34A06, night = 0xFFFBBF6B)          // warnings, readable on the panel
    val Green get() = pick(day = 0xFF047857, night = 0xFF5EDDB0)
    val Red get() = pick(day = 0xFFB91C1C, night = 0xFFFF9B93)
    val Sky get() = pick(day = 0xFFD7EEFC, night = 0xFF1B4664)
    val Outline get() = pick(day = 0xFFC7DDF0, night = 0xFF3A536C)         // quiet lines that only separate
    val Edge get() = pick(day = 0xFF6B87A1, night = 0xFF7E9AB4)            // the border that shows where a field or a button is
    val Background get() = pick(day = 0xFFF3F9FF, night = 0xFF0A1420)
}

/** Every colour Material asks for is Eagle's own, by day and by night: nothing falls back to its default purple. */
internal fun eagleColors(dark: Boolean) = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = EaglePalette.Cyan, onPrimary = EaglePalette.Abyss,
    primaryContainer = EaglePalette.Sky, onPrimaryContainer = EaglePalette.Ink,
    inversePrimary = EaglePalette.Sky, surfaceTint = EaglePalette.Cyan,
    secondary = EaglePalette.Violet, onSecondary = EaglePalette.Abyss,
    secondaryContainer = EaglePalette.Sky, onSecondaryContainer = EaglePalette.Ink,
    tertiary = EaglePalette.Amber, onTertiary = EaglePalette.Abyss,
    tertiaryContainer = EaglePalette.Raised, onTertiaryContainer = EaglePalette.Ink,
    error = EaglePalette.Red, onError = EaglePalette.Abyss,
    errorContainer = EaglePalette.Raised, onErrorContainer = EaglePalette.Red,
    background = EaglePalette.Background, onBackground = EaglePalette.Ink,
    surface = EaglePalette.Panel, onSurface = EaglePalette.Ink,
    surfaceVariant = EaglePalette.Raised, onSurfaceVariant = EaglePalette.Subtle,
    outline = EaglePalette.Edge, outlineVariant = EaglePalette.Outline,
    inverseSurface = EaglePalette.Ink, inverseOnSurface = EaglePalette.Panel,
    surfaceBright = EaglePalette.Panel, surfaceDim = EaglePalette.Raised,
    surfaceContainerLowest = EaglePalette.Background, surfaceContainerLow = EaglePalette.Panel,
    surfaceContainer = EaglePalette.Panel, surfaceContainerHigh = EaglePalette.Panel,
    surfaceContainerHighest = EaglePalette.Raised
)

/** The bars of the phone follow the colours of the screen between them. */
private fun paintBars(activity: Activity, dark: Boolean) {
    activity.window.statusBarColor = EaglePalette.Navy.toArgb()
    activity.window.navigationBarColor = EaglePalette.Panel.toArgb()
    WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
        isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
    }
}

private const val CHAT_WIDTH = 840

/** UI-08: on a tablet or a phone on its side a line stays short enough to read; the column stands in the middle. */
internal fun Modifier.readable(): Modifier = fillMaxWidth().wrapContentWidth().widthIn(max = CHAT_WIDTH.dp).fillMaxWidth()

@Composable
internal fun EagleVisualTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember(context) { TextSize.load(context); ThemeChoice.load(context); true }
    val dark = ThemeChoice.dark(ThemeChoice.mode, isSystemInDarkTheme())
    if (EaglePalette.dark != dark) EaglePalette.dark = dark
    SideEffect { (context as? Activity)?.let { paintBars(it, dark) } }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, TextSize.phoneScale(context) * TextSize.scale)) {
        MaterialTheme(colorScheme = eagleColors(dark)) {
            Box(Modifier.fillMaxSize().testTag("eagle-navy-gradient")
                .background(Brush.verticalGradient(listOf(EaglePalette.Navy, EaglePalette.WorkspaceGlow,
                    EaglePalette.Background, EaglePalette.Panel)))) {
                CompositionLocalProvider(LocalContentColor provides EaglePalette.Ink, content = content)
            }
        }
    }
}

/** Moves while Eagle works. When he turned animations off on his phone, it stays full and still (ACC-09). */
@Composable
internal fun pulse(on: Boolean): Float = if (!on) 1f else
    androidx.compose.animation.core.rememberInfiniteTransition(label = "pulse").animateFloat(0.3f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(700),
            androidx.compose.animation.core.RepeatMode.Reverse), label = "alpha").value
