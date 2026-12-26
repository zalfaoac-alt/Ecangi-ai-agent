package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.cleanv2.components.ThemeChoice.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class ThemeChoiceTest {
    @Test fun theStartValueFollowsThePhoneAndHisChoiceWins() {
        assertEquals(Mode.PHONE, ThemeChoice.valid(null))
        assertEquals(Mode.PHONE, ThemeChoice.valid("something else"))
        assertEquals(Mode.DARK, ThemeChoice.valid("DARK"))
        assertTrue(ThemeChoice.dark(Mode.PHONE, phoneIsDark = true))
        assertFalse(ThemeChoice.dark(Mode.PHONE, phoneIsDark = false))
        assertTrue(ThemeChoice.dark(Mode.DARK, phoneIsDark = false))
        assertFalse(ThemeChoice.dark(Mode.LIGHT, phoneIsDark = true))
    }

    @Test fun oneTapGoesRoundTheThreeChoices() {
        assertEquals(listOf(Mode.LIGHT, Mode.DARK, Mode.PHONE), Mode.entries.map(ThemeChoice::next))
        assertEquals("Look: dark", speaking("en") { ThemeChoice.title(Mode.DARK) })
        assertEquals("المظهر: مثل الهاتف", speaking("ar") { ThemeChoice.title(Mode.PHONE) })
    }

    private fun light(c: androidx.compose.ui.graphics.Color): Double {
        fun part(v: Float) = if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * part(c.red) + 0.7152 * part(c.green) + 0.0722 * part(c.blue)
    }

    private fun contrast(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color) =
        (max(light(a), light(b)) + 0.05) / (min(light(a), light(b)) + 0.05)

    @Test fun wordsAreReadableInBothLooks() {
        val before = EaglePalette.dark
        try { listOf(false, true).forEach(::readable) } finally { EaglePalette.dark = before }
    }

    private fun readable(dark: Boolean) {
        EaglePalette.dark = dark
        val p = EaglePalette
        val behind = listOf(p.Panel, p.Raised, p.Background, p.Navy)
        val pairs = behind.flatMap { b -> listOf(p.Ink to b, p.Subtle to b, p.Cyan to b) } +
            listOf(p.Amber to p.Panel, p.Green to p.Panel, p.Red to p.Panel,
                p.Abyss to p.Cyan, p.Abyss to p.Green, p.Ink to p.Sky)
        pairs.forEachIndexed { at, (words, back) ->
            assertTrue("pair $at, dark=$dark: ${contrast(words, back)}", contrast(words, back) >= 4.5)
        }
    }
}
