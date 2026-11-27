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

    @Test fun aCommandRunsWhenTheOwnerPauses() {
        assertEquals("افتح الإعدادات ثم البطارية", WakeCommand().hear("ايجل افتح الإعدادات ثم البطارية"))
    }

    @Test fun theNameAloneMakesTheNextUtteranceTheCommand() {
        val w = WakeCommand()
        assertNull(w.hear("نسر"))
        assertTrue(w.collecting)
        assertEquals("افتح الكاميرا", w.hear("افتح الكاميرا"))
        assertFalse(w.collecting)
    }

    @Test fun tappingWithNothingSaidGivesNoCommand() {
        val w = WakeCommand()
        assertNull(w.hear("إيجل"))
        assertNull(w.finishNow())
    }

    @Test fun nameAloneThenExecuteGivesNoEmptyCommand() {
        val w = WakeCommand()
        assertNull(w.hear("إيجل"))
        assertNull(w.hear("نفذ"))
        assertFalse(w.collecting)
    }

    @Test fun wordsThatOnlyContainExecuteStayInTheCommand() {
        assertEquals("ابحث عن المنفذين", WakeCommand().hear("إيجل ابحث عن المنفذين"))
    }

    @Test fun theNameMustBeAWholeWord() {
        assertNull(WakeCommand().hear("the beagle opened the door execute"))
        assertNull(WakeCommand().hear("eagles fly نفذ"))
    }

    @Test fun aLongSilenceAfterTheNameForgetsIt() {
        val w = WakeCommand()
        assertNull(w.hear("إيجل", now = 0))
        assertNull(w.hear("كلام التلفاز", now = WakeCommand.COLLECT_MS + 1))
        assertFalse(w.collecting)
    }

    @Test fun nasrWakesEagleToo() {
        assertEquals("افتح الصور", WakeCommand().hear("نسر، افتح الصور نفذ"))
        assertEquals("افتح الكاميرا", WakeCommand().hear("يا نسر افتح الكاميرا نفّذ"))
        assertNull(WakeCommand().hear("النسور تطير عالياً نفذ"))
    }

    @Test fun theNameInsideOtherTalkIsNotACommand() {
        assertNull(WakeCommand().hear("شفت النسر افتح جناحيه"))
        assertNull(WakeCommand().hear("we saw an eagle open its wings"))
    }

    @Test fun afterAnAnswerTheNameIsNotNeededForAMinute() {
        val w = WakeCommand()
        assertEquals("افتح الكاميرا", w.hear("نسر افتح الكاميرا", now = 0))
        w.openConversation(now = 1_000)
        assertEquals("وصور صورة", w.hear("وصور صورة", now = 10_000))
        w.openConversation(now = 11_000)
        assertNull(w.hear("خلص شكراً", now = 12_000))
        assertNull(w.hear("شو عم يصير بالأخبار", now = 13_000))  // conversation closed: TV talk ignored
    }

    @Test fun theWindowExpires() {
        val w = WakeCommand()
        w.openConversation(now = 0)
        assertNull(w.hear("شو عم يصير", now = WakeCommand.CONVERSE_MS + 1))
    }
}
