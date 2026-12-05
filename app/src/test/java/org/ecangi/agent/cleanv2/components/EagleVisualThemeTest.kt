package org.ecangi.agent.cleanv2.components

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EagleVisualThemeTest {
    private fun contrast(foreground: Float, background: Float) = (foreground + .05f) / (background + .05f)

    @Test fun homeShortcutColumnsPreserveTheReferenceAtNormalScaleAndReflowForAccessibility() {
        assertEquals(4, homeTileColumnCount(344f, 1f))
        assertEquals(2, homeTileColumnCount(343f, 1f))
        assertEquals(2, homeTileColumnCount(400f, 1.3f))
        assertEquals(1, homeTileColumnCount(400f, 2f))
        assertEquals(1, homeTileColumnCount(183f, 1f))
    }

    @Test fun referenceSurfacesKeepBrightTextAndFunctionalAccentsLegible() {
        assertTrue(contrast(EaglePalette.Ink.luminance(), EaglePalette.Raised.luminance()) >= 4.5f)
        assertTrue(contrast(EaglePalette.Amber.luminance(), EaglePalette.Panel.luminance()) >= 4.5f)
        assertTrue(contrast(EaglePalette.Cyan.luminance(), EaglePalette.Navy.luminance()) >= 4.5f)
        for (surface in listOf(EaglePalette.Navy, EaglePalette.WorkspaceGlow, EaglePalette.Panel)) {
            assertTrue(contrast(EaglePalette.Subtle.luminance(), surface.luminance()) >= 4.5f)
        }
        assertTrue(EaglePalette.Navy.luminance() > EaglePalette.Abyss.luminance())
    }
    @Test fun messageActionTintContrastsWithEveryChatBackgroundStop() {
        val backgrounds = listOf(EaglePalette.Navy, EaglePalette.WorkspaceGlow,
            androidx.compose.ui.graphics.Color(0xFF101A36), EaglePalette.Abyss, EaglePalette.Raised)
        assertTrue(backgrounds.all { contrast(EaglePalette.Subtle.luminance(), it.luminance()) >= 4.5f })
    }
}
