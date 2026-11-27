package org.ecangi.agent.iaaa.screen

import org.junit.Assert.*
import org.junit.Test

class WakeCommandTest {
    @Test fun speechWithoutTheNameIsIgnored() {
        val w = WakeCommand()
        assertNull(w.hear("افتح الكاميرا نفذ"))
        assertFalse(w.collecting)
    }

    @Test fun aCommandInOnePiece() {
        assertEquals("افتح الكاميرا", WakeCommand().hear("إيجل، افتح الكاميرا نفّذ"))
        assertEquals("open the settings", WakeCommand().hear("Eagle open the settings execute"))
    }

    @Test fun aLongCommandOverSeveralPausesWaitsForExecute() {
        val w = WakeCommand()
        assertNull(w.hear("ايجل افتح الإعدادات"))
        assertTrue(w.collecting)
        assertNull(w.hear("ثم ادخل إلى البطارية"))
        assertEquals("افتح الإعدادات ثم ادخل إلى البطارية وأخبرني بالنسبة", w.hear("وأخبرني بالنسبة نفذ"))
        assertFalse(w.collecting)
    }

    @Test fun tappingTheMicrophoneFinishesTheCommand() {
        val w = WakeCommand()
        assertNull(w.hear("إيجل افتح الصور"))
        assertEquals("افتح الصور", w.finishNow())
        assertNull(w.finishNow())
    }

    @Test fun nameAloneThenExecuteGivesNoEmptyCommand() {
        val w = WakeCommand()
        assertNull(w.hear("إيجل"))
        assertNull(w.hear("نفذ"))
        assertFalse(w.collecting)
    }

    @Test fun wordsThatOnlyContainExecuteDoNotEndTheCommand() {
        val w = WakeCommand()
        assertNull(w.hear("إيجل ابحث عن المنفذين"))
        assertTrue(w.collecting)
    }

    @Test fun theNameMustBeAWholeWord() {
        assertNull(WakeCommand().hear("the beagle opened the door execute"))
        assertNull(WakeCommand().hear("eagles fly نفذ"))
    }

    @Test fun aLongSilenceAfterTheNameForgetsTheCommand() {
        val w = WakeCommand()
        assertNull(w.hear("إيجل افتح الكاميرا", now = 0))
        assertNull(w.hear("كلام التلفاز نفذ", now = WakeCommand.COLLECT_MS + 1))
        assertFalse(w.collecting)
    }

    @Test fun nasrWakesEagleToo() {
        assertEquals("افتح الصور", WakeCommand().hear("نسر، افتح الصور نفذ"))
        assertEquals("افتح الكاميرا", WakeCommand().hear("يا نسر افتح الكاميرا نفّذ"))
        assertNull(WakeCommand().hear("النسور تطير عالياً نفذ"))
    }
}
