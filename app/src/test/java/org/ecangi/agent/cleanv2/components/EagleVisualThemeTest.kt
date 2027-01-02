package org.ecangi.agent.cleanv2.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EagleVisualThemeTest {
    @Test fun homeShortcutColumnsPreserveTheReferenceAtNormalScaleAndReflowForAccessibility() {
        assertEquals(4, homeTileColumnCount(344f, 1f))
        assertEquals(2, homeTileColumnCount(343f, 1f))
        assertEquals(2, homeTileColumnCount(400f, 1.3f))
        assertEquals(1, homeTileColumnCount(400f, 2f))
        assertEquals(1, homeTileColumnCount(183f, 1f))
    }

    @Test fun lightSkyThemeKeepsDarkTextAndFunctionalAccentsLegible() {
        // Owner's sky-blue light theme (Dec 10 2026): same WCAG 4.5:1 pairs as before, measured either way round.
        fun contrast(a: Float, b: Float) = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
        assertTrue(contrast(EaglePalette.Ink.luminance(), EaglePalette.Raised.luminance()) >= 4.5f)
        assertTrue(contrast(EaglePalette.Amber.luminance(), EaglePalette.Panel.luminance()) >= 4.5f)
        assertTrue(contrast(EaglePalette.Cyan.luminance(), EaglePalette.Navy.luminance()) >= 4.5f)
        // text on a sky-blue button
        assertTrue(contrast(EaglePalette.Abyss.luminance(), EaglePalette.Cyan.luminance()) >= 4.5f)
        assertTrue(contrast(EaglePalette.Abyss.luminance(), EaglePalette.Green.luminance()) >= 4.5f)
        for (surface in listOf(EaglePalette.Navy, EaglePalette.WorkspaceGlow, EaglePalette.Panel,
            EaglePalette.Background)) {
            assertTrue(contrast(EaglePalette.Subtle.luminance(), surface.luminance()) >= 4.5f)
            assertTrue(EaglePalette.Ink.luminance() < surface.luminance())   // light surfaces, dark text
        }
    }

    /** UI-02, 05, 06, ACC-03: every pair Material draws, in both looks; 4.5:1 for words, 3:1 for edges and icons. */
    @Test fun everyPairOfColoursIsReadableByDayAndByNight() {
        fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + .05f) / (
            minOf(a.luminance(), b.luminance()) + .05f)
        try {
            for (night in listOf(false, true)) {
                EaglePalette.dark = night
                val c = eagleColors(night)
                val words = mapOf("primary" to (c.onPrimary to c.primary),
                    "secondary" to (c.onSecondary to c.secondary),
                    "tertiary" to (c.onTertiary to c.tertiary), "error" to (c.onError to c.error),
                    "primaryContainer" to (c.onPrimaryContainer to c.primaryContainer),
                    "secondaryContainer" to (c.onSecondaryContainer to c.secondaryContainer),
                    "tertiaryContainer" to (c.onTertiaryContainer to c.tertiaryContainer),
                    "errorContainer" to (c.onErrorContainer to c.errorContainer),
                    "inverse" to (c.inverseOnSurface to c.inverseSurface))
                words.forEach { (name, pair) -> assertTrue("$name night=$night",
                    contrast(pair.first, pair.second) >= 4.5f) }
                val grounds = listOf(c.background, c.surface, c.surfaceVariant, c.surfaceContainerLowest,
                    c.surfaceContainerLow,
                    c.surfaceContainer, c.surfaceContainerHigh, c.surfaceContainerHighest, c.surfaceBright,
                    c.surfaceDim)
                val inks = mapOf("ink" to c.onSurface, "subtle" to c.onSurfaceVariant, "primary" to c.primary,
                    "secondary" to c.secondary, "tertiary" to c.tertiary, "error" to c.error,
                    "green" to EaglePalette.Green)
                for (ground in grounds) {
                    inks.forEach { (name, ink) -> assertTrue("$name on $ground night=$night: ${contrast(ink, ground)}",
                        contrast(ink, ground) >= 4.5f) }
                    assertTrue("edge on $ground night=$night: ${contrast(c.outline, ground)}",
                        contrast(c.outline, ground) >= 3f)
                }
            }
        } finally { EaglePalette.dark = false }
    }

    /** UI-01, 02: screens take their colours and letters from the theme, so one look holds everywhere. */
    @Test fun noScreenBringsItsOwnColoursOrLetterSizes() {
        val own = java.io.File("src/main/java/org/ecangi/agent/cleanv2").walkTopDown().filter { it.extension == "kt" }
            // the palette, file-type badges, photos on black
            .filterNot { it.name in setOf("EagleVisualTheme.kt", "FileKind.kt", "PictureZoom.kt") }
            .filter { file -> Regex("Color\\(0x|Color\\.(White|Black|Red|Green|Gray|Yellow|Blue)\\b|fontSize *= " +
                "*[0-9.]+\\.sp").containsMatchIn(file.readText()) }
            .map { it.name }.toList()
        assertEquals(emptyList<String>(), own)
    }

    /** UI-03: small icons beside words are 18, icons on tiles 22, all others Material's 24. */
    @Test fun iconsHaveOnlyTheAgreedSizes() {
        val sizes = java.io.File("src/main/java/org/ecangi/agent/cleanv2").walkTopDown().filter { it.extension == "kt" }
            .flatMap { file -> Regex("Icon\\([^\\n]*Modifier\\.size\\((\\d+)\\.dp\\)").findAll(file.readText()).map {
                it.groupValues[1].toInt() } }.toSet()
        assertEquals(setOf(18, 22), sizes)
    }
}
