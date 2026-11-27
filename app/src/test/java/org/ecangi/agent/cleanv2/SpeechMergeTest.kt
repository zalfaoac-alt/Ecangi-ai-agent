package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class SpeechMergeTest {
    @Test fun aSentenceCutByAPauseIsOneRequest() {
        val m = SpeechMerge()
        m.add("افتحلي", 0); m.add("الكاميرا الأمامية", 900)
        assertNull(m.take(1_500))                                   // he may still be talking
        assertEquals("افتحلي الكاميرا الأمامية", m.take(900 + SpeechMerge.SETTLE_MS))
        assertFalse(m.active)
    }

    @Test fun tappingTheMicSendsAtOnceAndEmptyPiecesAreIgnored() {
        val m = SpeechMerge(); m.add("  ", 0); assertFalse(m.active)
        m.add("شو الطقس", 0); assertEquals("شو الطقس", m.take(10, force = true))
    }

    @Test fun nothingIsSentWhileHeIsTalkingEvenAfterALongPause() {
        val m = SpeechMerge()
        m.add("ذكرني بكرا", 0); m.speaking(true, 500)                  // he goes on talking
        assertNull(m.take(10_000))
        m.speaking(false, 10_000)                                       // he stopped now: the wait starts now
        assertNull(m.take(10_500)); assertNotNull(m.take(10_000 + SpeechMerge.SETTLE_MS))
    }

    @Test fun aSentenceLeftHangingWaitsLongerAndAQuestionLess() {
        assertTrue(SpeechMerge.waitFor("ابعت لريتا إنو") > SpeechMerge.waitFor("ابعت لريتا إنو جايي"))
        assertTrue(SpeechMerge.waitFor("send it to Rita and") > SpeechMerge.SETTLE_MS)
        assertTrue(SpeechMerge.waitFor("شو الطقس؟") < SpeechMerge.SETTLE_MS)
        assertTrue(SpeechMerge.waitFor("إيجل") > SpeechMerge.SETTLE_MS)            // one word: he is probably going on
    }

    @Test fun theSamePieceTwiceCountsOnce() {
        val m = SpeechMerge(); m.add("وقف", 0); m.add("وقف", 300)
        assertEquals("وقف", m.take(0, force = true))
    }

    @Test fun aStuckTalkingSignalNeverHoldsHisRequestForever() {
        val m = SpeechMerge(); m.add("افتح الكاميرا", 0); m.speaking(true, 100)     // a cough; no end-of-speech ever comes
        assertNull(m.take(10_000))
        assertNotNull(m.take(15_200))                                              // released after 15 s
    }
}
