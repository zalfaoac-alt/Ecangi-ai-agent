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
}
