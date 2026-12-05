package org.ecangi.agent.cleanv2.components

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class EagleVisualThemeTest {
    @Test fun referenceSurfacesKeepBrightTextAndFunctionalAccentsLegible() {
        fun contrast(foreground: Float, background: Float) = (foreground + .05f) / (background + .05f)
        assertTrue(contrast(EaglePalette.Ink.luminance(), EaglePalette.Raised.luminance()) >= 4.5f)
        assertTrue(contrast(EaglePalette.Amber.luminance(), EaglePalette.Panel.luminance()) >= 4.5f)
        assertTrue(contrast(EaglePalette.Cyan.luminance(), EaglePalette.Navy.luminance()) >= 4.5f)
        assertTrue(EaglePalette.Navy.luminance() > EaglePalette.Abyss.luminance())
    }
}
